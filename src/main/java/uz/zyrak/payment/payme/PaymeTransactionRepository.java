package uz.zyrak.payment.payme;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PaymeTransactionRepository extends JpaRepository<PaymeTransaction, Long> {

    Optional<PaymeTransaction> findByPaymeId(String paymeId);

    List<PaymeTransaction> findByPaymeTimeBetweenOrderByPaymeTimeAsc(long from, long to);
}
