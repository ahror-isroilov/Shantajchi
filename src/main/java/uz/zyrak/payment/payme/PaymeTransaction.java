package uz.zyrak.payment.payme;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "payme_transactions")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymeTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "payme_id", nullable = false, unique = true, length = 24)
    private String paymeId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "plan", nullable = false, length = 20)
    private String plan;

    @Column(name = "amount_tiyin", nullable = false)
    private Long amountTiyin;

    @Column(name = "state", nullable = false)
    private Integer state;

    @Column(name = "reason")
    private Integer reason;

    @Column(name = "payme_time", nullable = false)
    private Long paymeTime;

    @Column(name = "payme_system_time", nullable = false)
    private Long paymeSystemTime;

    @Column(name = "perform_time")
    private Long performTime;

    @Column(name = "cancel_time")
    private Long cancelTime;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
