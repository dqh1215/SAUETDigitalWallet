CREATE TABLE IF NOT EXISTS `idempotency_keys` (
  `id`             bigint       NOT NULL AUTO_INCREMENT,
  `user_id`        bigint       NOT NULL,
  `idem_key`       varchar(64)  COLLATE utf8mb4_unicode_ci NOT NULL,
  `request_hash`   char(64)     COLLATE utf8mb4_unicode_ci NOT NULL,
  `transaction_id` bigint       DEFAULT NULL,
  `created_at`     datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `expires_at`     datetime(3)  NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_idem_user_key` (`user_id`,`idem_key`),
  KEY `idx_idem_expires` (`expires_at`),
  KEY `fk_idem_tx` (`transaction_id`),
  CONSTRAINT `fk_idem_tx` FOREIGN KEY (`transaction_id`) REFERENCES `transactions` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
