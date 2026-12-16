-- 100 users / 100 VND wallets; 200,000 transfers, 20,000 of them touch wallet 1 (half as source, half as target).
SET SESSION cte_max_recursion_depth=1000000;
INSERT INTO users(id,username,password_hash,full_name,email) WITH RECURSIVE s(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM s WHERE n<100) SELECT n, CONCAT('u',n), 'x', 'U', CONCAT('u',n,'@x.io') FROM s;
INSERT INTO wallets(id,user_id,wallet_number,balance,currency,is_default,status) WITH RECURSIVE s(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM s WHERE n<100) SELECT n,n,CONCAT('WAL',n),0,'VND',1,'ACTIVE' FROM s;
INSERT INTO transactions(reference_code,type,source_wallet_id,target_wallet_id,amount,created_at) WITH RECURSIVE s(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM s WHERE n<20000) SELECT UUID(),'TRANSFER', IF(n%2=0,1,2+(n%99)), IF(n%2=0,2+(n%99),1), 1000, TIMESTAMP('2026-01-01') + INTERVAL n SECOND FROM s;
INSERT INTO transactions(reference_code,type,source_wallet_id,target_wallet_id,amount,created_at) WITH RECURSIVE s(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM s WHERE n<180000) SELECT UUID(),'TRANSFER', 2+(n%99), 2+((n+50)%99), 1000, TIMESTAMP('2026-01-01') + INTERVAL n SECOND FROM s;
ANALYZE TABLE transactions;
