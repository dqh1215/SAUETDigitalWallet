package sa.uet.digitalwallet_system.adapter.out.persistence;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.UserJpaEntity;
import sa.uet.digitalwallet_system.adapter.out.persistence.mapper.UserMapper;
import sa.uet.digitalwallet_system.adapter.out.persistence.repository.UserRepository;
import sa.uet.digitalwallet_system.domain.exception.DuplicateUserException;
import sa.uet.digitalwallet_system.domain.model.User;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserPersistenceAdapterTest {

    private final UserRepository repository = mock(UserRepository.class);
    private final UserMapper mapper = mock(UserMapper.class);
    private final UserPersistenceAdapter adapter = new UserPersistenceAdapter(repository, mapper);

    @Test
    void mapsUsernameUniqueViolationToDuplicateUserException() {
        User user = User.builder().username("alice").email("alice@test.com").build();
        UserJpaEntity entity = new UserJpaEntity();
        when(mapper.toEntity(user)).thenReturn(entity);
        when(repository.saveAndFlush(entity)).thenThrow(new DataIntegrityViolationException(
                "could not execute statement",
                new RuntimeException("Duplicate entry 'alice' for key 'users.uq_users_username'")));

        DuplicateUserException ex = assertThrows(DuplicateUserException.class, () -> adapter.save(user));
        assertEquals("Already exists: username", ex.getMessage());
    }

    @Test
    void mapsEmailUniqueViolationToDuplicateUserException() {
        User user = User.builder().username("alice").email("alice@test.com").build();
        UserJpaEntity entity = new UserJpaEntity();
        when(mapper.toEntity(user)).thenReturn(entity);
        when(repository.saveAndFlush(entity)).thenThrow(new DataIntegrityViolationException(
                "could not execute statement",
                new RuntimeException("Duplicate entry 'alice@test.com' for key 'users.uq_users_email'")));

        DuplicateUserException ex = assertThrows(DuplicateUserException.class, () -> adapter.save(user));
        assertEquals("Already exists: email", ex.getMessage());
    }

    @Test
    void rethrowsUnrelatedIntegrityViolation() {
        User user = User.builder().username("alice").email("alice@test.com").build();
        UserJpaEntity entity = new UserJpaEntity();
        when(mapper.toEntity(user)).thenReturn(entity);
        DataIntegrityViolationException original = new DataIntegrityViolationException(
                "constraint failed", new RuntimeException("chk_users_role violated"));
        when(repository.saveAndFlush(entity)).thenThrow(original);

        DataIntegrityViolationException thrown = assertThrows(
                DataIntegrityViolationException.class, () -> adapter.save(user));
        assertSame(original, thrown);
    }
}
