package sa.uet.digitalwallet_system.adapter.out.persistence.entity;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;

import java.time.LocalDateTime;

@Entity
@Table(name = "idempotency_keys",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uq_idem_user_key",
                        columnNames = {"user_id", "idem_key"}
                )
        },
        indexes = {
                @Index(name = "idx_idem_expires", columnList = "expires_at")
        })
@Data
@AllArgsConstructor
@NoArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class IdempotencyJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    Long id;

    @Column(name = "user_id", nullable = false)
    Long userId;

    @Column(name = "idem_key", nullable = false, length = 64)
    String idemKey;

    @Column(name = "request_hash", nullable = false, length = 64, columnDefinition = "char(64)")
    String requestHash;

    @Column(name = "transaction_id")
    Long transactionId;

    @Column(name = "created_at", nullable = false, updatable = false)
    LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    LocalDateTime expiresAt;
}
