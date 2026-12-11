package sa.uet.digitalwallet_system.adapter.out.persistence.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.WalletJpaEntity;
import sa.uet.digitalwallet_system.domain.model.Wallet;

@Mapper(componentModel = "spring")
public interface WalletMapper {

    @Mapping(target = "currency", source = "currency")
    @Mapping(target = "isDefault", source = "isDefault")
    Wallet toDomain(WalletJpaEntity entity);

    @Mapping(target = "currency", source = "currency")
    @Mapping(target = "isDefault", source = "isDefault")
    WalletJpaEntity toEntity(Wallet domain);
}