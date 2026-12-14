package sa.uet.digitalwallet_system.adapter.out.persistence;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.TransactionJpaEntity;
import sa.uet.digitalwallet_system.adapter.out.persistence.mapper.TransactionEntityMapper;
import sa.uet.digitalwallet_system.adapter.out.persistence.repository.TransactionRepository;
import sa.uet.digitalwallet_system.application.port.out.LoadTransactionPort;
import sa.uet.digitalwallet_system.application.port.out.SaveTransactionPort;
import sa.uet.digitalwallet_system.domain.model.Transaction;
import sa.uet.digitalwallet_system.domain.model.TransactionCursor;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class TransactionPersistenceAdapter implements SaveTransactionPort, LoadTransactionPort {

    private final TransactionRepository transactionRepository;
    private final TransactionEntityMapper transactionEntityMapper;

    @Override
    public Transaction save(Transaction transaction) {
        TransactionJpaEntity entity = transactionEntityMapper.toEntity(transaction);
        TransactionJpaEntity saved = transactionRepository.save(entity);
        return transactionEntityMapper.toDomain(saved);
    }

    @Override
    public List<Transaction> loadByWalletId(Long walletId) {
        return transactionRepository.findByWalletId(walletId)
                .stream()
                .map(transactionEntityMapper::toDomain)
                .collect(Collectors.toList());
    }

    @Override
    public List<Transaction> loadPageByWalletId(Long walletId, TransactionCursor after, int limit) {
        return transactionRepository.findPageByWalletId(walletId, after.createdAt(), after.id(), limit)
                .stream()
                .map(transactionEntityMapper::toDomain)
                .collect(Collectors.toList());
    }

    @Override
    public Optional<Transaction> loadById(Long id) {
        return transactionRepository.findById(id)
                .map(transactionEntityMapper::toDomain);
    }
}
