package uz.shantajchi.bot.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import uz.shantajchi.bot.MemberProfile;
import uz.shantajchi.bot.MemberProfileId;

import java.util.List;
import java.util.Optional;

@Repository
public interface MemberProfileRepository extends JpaRepository<MemberProfile, Long> {
    List<MemberProfile> findByIdGroupId(Long groupId);

    Optional<MemberProfile> findById(MemberProfileId id);
}
