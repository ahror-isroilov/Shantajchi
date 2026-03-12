package uz.shantajchi.group.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import uz.shantajchi.group.GroupConfig;

@Repository
public interface GroupConfigRepository extends JpaRepository<GroupConfig, Long> {
}
