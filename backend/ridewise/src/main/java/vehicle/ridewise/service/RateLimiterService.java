package vehicle.ridewise.service;

import org.springframework.stereotype.Service;
import vehicle.ridewise.exception.ApiException;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded in-memory fixed-window rate limiter for high-cost or abuse-prone endpoints.
 */
@Service
public class RateLimiterService {

    private static final int MAX_TRACKED = 50_000;

    private static final class Window {
        int count;
        long windowStart;
        long windowMs;
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public void check(String bucket, String key, int maxRequests, long windowMs, String message) {
        if (key == null || key.isBlank()) return;
        String mapKey = bucket + ":" + key;
        long now = System.currentTimeMillis();

        if (windows.size() >= MAX_TRACKED && !windows.containsKey(mapKey)) {
            purgeExpired(now);
            if (windows.size() >= MAX_TRACKED) {
                evictExcess(MAX_TRACKED / 10);
            }
        }

        Window w = windows.computeIfAbsent(mapKey, k -> {
            Window nw = new Window();
            nw.windowStart = now;
            nw.windowMs = windowMs;
            return nw;
        });

        synchronized (w) {
            if (now - w.windowStart >= windowMs) {
                w.windowStart = now;
                w.windowMs = windowMs;
                w.count = 0;
            }
            if (w.count >= maxRequests) {
                throw ApiException.tooManyRequests(message);
            }
            w.count++;
        }
    }

    private void purgeExpired(long now) {
        windows.entrySet().removeIf(entry -> {
            Window w = entry.getValue();
            synchronized (w) {
                return now - w.windowStart >= w.windowMs;
            }
        });
    }

    private void evictExcess(int count) {
        int removed = 0;
        for (String key : windows.keySet()) {
            if (removed >= count) break;
            if (windows.remove(key) != null) removed++;
        }
    }
}
