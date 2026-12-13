package sa.uet.digitalwallet_system.application.port.in;

import lombok.Value;

@Value
public class CreateWalletCommand {
    Long userId;
    String currency;
}