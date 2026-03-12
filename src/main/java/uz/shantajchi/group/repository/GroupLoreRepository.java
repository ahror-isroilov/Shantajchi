package uz.shantajchi.group.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import uz.shantajchi.group.GroupLore;
import uz.shantajchi.group.GroupLoreId;

import java.util.List;
import java.util.Optional;

@Repository
public interface GroupLoreRepository extends JpaRepository<GroupLore, Long> {
    List<GroupLore> findByIdGroupId(Long groupId);

    Optional<GroupLore> findById(GroupLoreId id);
}
