package sa.uet.digitalwallet_system.application.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import sa.uet.digitalwallet_system.application.port.in.LoginCommand;
import sa.uet.digitalwallet_system.application.port.in.LoginUseCase;
import sa.uet.digitalwallet_system.application.port.out.LoadUserPort;
import sa.uet.digitalwallet_system.application.port.out.PasswordVerifierPort;
import sa.uet.digitalwallet_system.application.port.out.TokenGeneratorPort;
import sa.uet.digitalwallet_system.domain.exception.InvalidCredentialsException;
import sa.uet.digitalwallet_system.domain.model.User;

@Service
@RequiredArgsConstructor
public class LoginService implements LoginUseCase {

    private final LoadUserPort loadUserPort;
    private final PasswordVerifierPort passwordVerifierPort;
    private final TokenGeneratorPort tokenGeneratorPort;

    /**
     * Not transactional on purpose: the lookup is a single query, and BCrypt verification
     * (~100 ms of CPU) must not run while holding a pooled DB connection.
     */
    @Override
    public String login(LoginCommand command) {
        User user = loadUserPort.loadByUsername(command.getUsername())
                .orElseThrow(InvalidCredentialsException::new);

        if (!passwordVerifierPort.matches(command.getPassword(), user.getPasswordHash())) {
            throw new InvalidCredentialsException();
        }

        return tokenGeneratorPort.generateToken(user);
    }
}
