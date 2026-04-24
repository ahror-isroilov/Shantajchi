package uz.zyrak.bot.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import uz.zyrak.bot.MemberProfile;
import uz.zyrak.bot.MemberProfileId;

import java.util.List;
import java.util.Optional;

@Repository
public interface MemberProfileRepository extends JpaRepository<MemberProfile, Long> {
    @Query(value = "SELECT * FROM member_profiles WHERE group_id = :groupId ORDER BY RANDOM() LIMIT 25", nativeQuery = true)
    List<MemberProfile> findRandom25ByGroupId(@Param("groupId") Long groupId);

    List<MemberProfile> findByIdGroupId(Long groupId);
    Page<MemberProfile> findByIdGroupId(Long groupId, Pageable pageable);

    Optional<MemberProfile> findById(MemberProfileId id);

    Optional<MemberProfile> findByIdGroupIdAndUsername(Long groupId, String username);

    long countByIdGroupId(Long groupId);
}