package uz.shantajchi.group.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import uz.shantajchi.group.Group;

import java.util.List;
import java.util.Optional;

public interface GroupRepository extends JpaRepository<Group, Long> {

    Optional<Group> findByGroupId(Long groupId);
    Optional<Group> findByGroupIdAndActiveTrue(Long groupId);
    List<Group> findAllByActiveTrue();

    @Modifying
    @Query(value = """
            INSERT INTO groups (group_id, owner_id, title, language, active, added_at, last_active_at)
            VALUES (:groupId, :ownerId, :title, 'uz', true, NOW(), NOW())
            ON CONFLICT (group_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("groupId") Long groupId,
                       @Param("ownerId") Long ownerId,
                       @Param("title") String title);

    @Modifying
    @Query(value = """
            UPDATE groups SET active = true, title = :title, last_active_at = NOW()
            WHERE group_id = :groupId
            """, nativeQuery = true)
    void reactivate(@Param("groupId") Long groupId, @Param("title") String title);
}