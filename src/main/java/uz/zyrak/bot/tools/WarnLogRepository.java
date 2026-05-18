package uz.zyrak.bot.tools;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface WarnLogRepository extends JpaRepository<UserWarnLog, Long> {

    List<UserWarnLog> findByGroupIdAndUserIdAndExpiresAtAfter(
            Long groupId, Long userId, LocalDateTime now);

    int countByGroupIdAndUserIdAndExpiresAtAfter(
            Long groupId, Long userId, LocalDateTime now);
}
