package sa.uet.digitalwallet_system.adapter.out.persistence.entity;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;

import java.time.LocalDateTime;

@Entity
@Table(name = "wallets", uniqueConstraints = {
        @UniqueConstraint(
                name = "uq_wallets_number",
                columnNames = "wallet_number"
        ),
        @UniqueConstraint(
                name = "uq_wallets_user_currency",
                columnNames = {"user_id", "currency"}
        )
})
@Data
@AllArgsConstructor
@NoArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class WalletJpaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    Long id;

    @Column(name = "user_id", nullable = false)
    Long userId;

    @Column(name = "wallet_number", nullable = false, length = 30)
    String walletNumber;

    @Column(name = "balance", nullable = false)
    Long balance;

    @Column(name = "currency", nullable = false, length = 3)
    String currency;

    @Column(name = "is_default", nullable = false)
    Boolean isDefault;

    @Column(name = "status", nullable = false, length = 20)
    String status;

    @Version
    @Column(name = "version", nullable = false)
    Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    LocalDateTime updatedAt;
}