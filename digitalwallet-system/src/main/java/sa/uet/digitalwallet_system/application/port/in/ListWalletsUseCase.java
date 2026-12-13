package sa.uet.digitalwallet_system.application.port.in;

import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.util.List;

public interface ListWalletsUseCase {

    List<Wallet> listWallets(Long userId);
}