package uz.zyrak.group.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import uz.zyrak.group.GroupTelegramAdmin;
import uz.zyrak.group.GroupTelegramAdminId;

import java.util.List;

public interface GroupTelegramAdminRepository
        extends JpaRepository<GroupTelegramAdmin, GroupTelegramAdminId> {

    List<GroupTelegramAdmin> findByIdGroupId(Long groupId);

    List<GroupTelegramAdmin> findByIdTelegramUserId(Long telegramUserId);

    boolean existsByIdGroupIdAndIdTelegramUserId(Long groupId, Long telegramUserId);

    @Modifying
    @Query("DELETE FROM GroupTelegramAdmin g WHERE g.id.groupId = :groupId")
    void deleteByGroupId(@Param("groupId") Long groupId);

    @Modifying
    @Query("""
            DELETE FROM GroupTelegramAdmin g
            WHERE g.id.groupId = :groupId AND g.id.telegramUserId = :telegramUserId
            """)
    void deleteByGroupIdAndTelegramUserId(
            @Param("groupId") Long groupId,
            @Param("telegramUserId") Long telegramUserId);
}