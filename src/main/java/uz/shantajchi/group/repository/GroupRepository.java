package uz.shantajchi.group.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import uz.shantajchi.group.Group;

import java.util.List;
import java.util.Optional;

@Repository
public interface GroupRepository extends JpaRepository<Group, Long> {
    Optional<Group> findByGroupId(Long groupId);
    Optional<Group> findByGroupIdAndActiveTrue(Long groupId);
    List<Group> findAllByActiveTrue();
}
