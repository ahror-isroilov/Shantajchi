package uz.shantajchi.bot.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import uz.shantajchi.bot.BotMood;

@Repository
public interface BotMoodRepository extends JpaRepository<BotMood, Long> {
}
