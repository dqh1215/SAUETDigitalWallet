package sa.uet.digitalwallet_system.adapter.out.persistence.mapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mapstruct.factory.Mappers;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.WalletJpaEntity;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class WalletMapperTest {
    private final WalletMapper mapper = Mappers.getMapper(WalletMapper.class);

    @Test
    void mapsNewWalletWithoutInventingAnId() {
        Wallet newWallet = Wallet.builder().userId(1L).walletNumber("123456789012")
                .currency("USD").isDefault(false).balance(0L).version(0L).status("ACTIVE").build();

        WalletJpaEntity entity = mapper.toEntity(newWallet);

        assertNull(entity.getId());
        assertEquals(newWallet, mapper.toDomain(entity));
    }

    @ParameterizedTest
    @CsvSource({"VND, true, 125000", "USD, false, 725"})
    void preservesCurrencyDefaultAndIntegerBalanceInBothDirections(
            String currency, boolean isDefault, long balance) {
        LocalDateTime createdAt = LocalDateTime.of(2026, 10, 1, 12, 0);
        WalletJpaEntity entity = new WalletJpaEntity();
        entity.setId(10L);
        entity.setUserId(1L);
        entity.setWalletNumber("123456789012");
        entity.setBalance(balance);
        entity.setCurrency(currency);
        entity.setIsDefault(isDefault);
        entity.setStatus("ACTIVE");
        entity.setVersion(3L);
        entity.setCreatedAt(createdAt);
        entity.setUpdatedAt(createdAt.plusDays(1));

        Wallet domain = mapper.toDomain(entity);

        assertAll(
                () -> assertEquals(currency, domain.getCurrency()),
                () -> assertEquals(isDefault, domain.getIsDefault()),
                () -> assertEquals(balance, domain.getBalance()),
                () -> assertEquals(3L, domain.getVersion()),
                () -> assertEquals(entity, mapper.toEntity(domain)));
    }
}
