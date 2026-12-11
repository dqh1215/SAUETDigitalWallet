package sa.uet.digitalwallet_system.adapter.out.persistence.mapper;

import org.mapstruct.Mapper;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.IdempotencyJpaEntity;
import sa.uet.digitalwallet_system.domain.model.IdempotencyRecord;

@Mapper(componentModel = "spring")
public interface IdempotencyMapper {
    IdempotencyRecord toDomain(IdempotencyJpaEntity entity);
    IdempotencyJpaEntity toEntity(IdempotencyRecord domain);
}
