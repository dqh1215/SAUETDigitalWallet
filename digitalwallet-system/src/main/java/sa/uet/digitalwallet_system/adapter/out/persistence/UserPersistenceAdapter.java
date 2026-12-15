package sa.uet.digitalwallet_system.adapter.out.persistence;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.UserJpaEntity;
import sa.uet.digitalwallet_system.adapter.out.persistence.mapper.UserMapper;
import sa.uet.digitalwallet_system.adapter.out.persistence.repository.UserRepository;
import sa.uet.digitalwallet_system.application.port.out.LoadUserPort;
import sa.uet.digitalwallet_system.application.port.out.SaveUserPort;
import sa.uet.digitalwallet_system.domain.exception.DuplicateUserException;
import sa.uet.digitalwallet_system.domain.model.User;

import java.util.Optional;

@Component
@RequiredArgsConstructor
public class UserPersistenceAdapter implements LoadUserPort, SaveUserPort {

    private static final String UQ_USERNAME = "uq_users_username";
    private static final String UQ_EMAIL = "uq_users_email";

    private final UserRepository userRepository;
    private final UserMapper userMapper;

    @Override
    public Optional<User> loadByUsername(String username) {
        return userRepository.findByUsername(username)
                .map(userMapper::toDomain);
    }

    @Override
    public User save(User user) {
        UserJpaEntity entity = userMapper.toEntity(user);
        try {
            UserJpaEntity saved = userRepository.saveAndFlush(entity);
            return userMapper.toDomain(saved);
        } catch (DataIntegrityViolationException ex) {
            if (hasConstraint(ex, UQ_USERNAME)) {
                throw new DuplicateUserException("username");
            }
            if (hasConstraint(ex, UQ_EMAIL)) {
                throw new DuplicateUserException("email");
            }
            throw ex;
        }
    }

    private boolean hasConstraint(Throwable ex, String constraintName) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            String msg = t.getMessage();
            if (msg != null && msg.contains(constraintName)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean existsByUsername(String username) {
        return userRepository.existsByUsername(username);
    }

    @Override
    public boolean existsByEmail(String email) {
        return userRepository.existsByEmail(email);
    }
}
