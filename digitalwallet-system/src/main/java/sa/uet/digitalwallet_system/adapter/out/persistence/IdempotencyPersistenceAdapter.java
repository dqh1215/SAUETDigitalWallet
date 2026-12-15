package sa.uet.digitalwallet_system.adapter.out.persistence;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.IdempotencyJpaEntity;
import sa.uet.digitalwallet_system.adapter.out.persistence.mapper.IdempotencyMapper;
import sa.uet.digitalwallet_system.adapter.out.persistence.repository.IdempotencyRepository;
import sa.uet.digitalwallet_system.application.port.out.IdempotencyPort;
import sa.uet.digitalwallet_system.domain.exception.DuplicateIdempotencyKeyException;
import sa.uet.digitalwallet_system.domain.model.IdempotencyRecord;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class IdempotencyPersistenceAdapter implements IdempotencyPort {

    private static final String UNIQUE_CONSTRAINT = "uq_idem_user_key";

    private final IdempotencyRepository repository;
    private final IdempotencyMapper mapper;

    @Override
    public IdempotencyRecord insert(Long userId, String idemKey, String requestHash, LocalDateTime expiresAt) {
        IdempotencyJpaEntity entity = new IdempotencyJpaEntity();
        entity.setUserId(userId);
        entity.setIdemKey(idemKey);
        entity.setRequestHash(requestHash);
        entity.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        entity.setExpiresAt(expiresAt);
        try {
            return mapper.toDomain(repository.saveAndFlush(entity));
        } catch (DataIntegrityViolationException ex) {
            if (isIdempotencyUniqueViolation(ex)) {
                throw new DuplicateIdempotencyKeyException(userId, idemKey);
            }
            throw ex; // lỗi ràng buộc khác: không được nuốt
        }
    }

    @Override
    public Optional<IdempotencyRecord> findByUserIdAndKey(Long userId, String idemKey) {
        return repository.findByUserIdAndIdemKey(userId, idemKey).map(mapper::toDomain);
    }

    @Override
    public boolean attachTransaction(Long idempotencyId, Long transactionId) {
        return repository.attachTransaction(idempotencyId, transactionId) == 1;
    }

    @Override
    public int deleteExpired(LocalDateTime now) {
        return repository.deleteExpired(now);
    }

    @Override
    public int deleteExpiredBatch(LocalDateTime now, int batchSize) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be >= 1");
        }
        return repository.deleteExpiredBatch(now, batchSize);
    }

    private boolean isIdempotencyUniqueViolation(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            String msg = t.getMessage();
            if (msg != null && msg.contains(UNIQUE_CONSTRAINT)) {
                return true;
            }
        }
        return false;
    }
}
