package vehicle.ridewise.repository;

import vehicle.ridewise.entity.Connection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

public interface ConnectionRepository extends JpaRepository<Connection, Long> {

    // Get all accepted connection IDs for a user (just the IDs, not full user objects)
    @Query("SELECT c.connectedUserId FROM Connection c WHERE c.userId = :userId AND (c.status IS NULL OR c.status = 'ACCEPTED')")
    List<Long> findConnectedUserIds(@Param("userId") Long userId);

    // Incoming pending requests where another user wants to connect with :userId
    @Query("SELECT c FROM Connection c WHERE c.connectedUserId = :userId AND c.status = 'PENDING' ORDER BY c.createdAt DESC")
    List<Connection> findIncomingPendingRequests(@Param("userId") Long userId);

    // Check if an accepted connection already exists
    @Query("SELECT (COUNT(c) > 0) FROM Connection c WHERE c.userId = :userId AND c.connectedUserId = :connectedUserId AND (c.status IS NULL OR c.status = 'ACCEPTED')")
    boolean existsByUserIdAndConnectedUserId(@Param("userId") Long userId, @Param("connectedUserId") Long connectedUserId);

    java.util.Optional<Connection> findByUserIdAndConnectedUserId(Long userId, Long connectedUserId);

    // Delete a connection
    void deleteByUserIdAndConnectedUserId(Long userId, Long connectedUserId);

    // ── Cleanup queries ──

    // Delete all connections involving a specific user (both directions)
    @Modifying
    @Transactional
    void deleteByUserIdOrConnectedUserId(Long userId, Long connectedUserId);
}