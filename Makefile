.PHONY: up down build logs restart clean check api-test

# Khởi động toàn bộ stack (build nếu cần)
up:
	docker compose up -d --build

# Dừng toàn bộ stack
down:
	docker compose down

# Build lại image (không cache)
build:
	docker compose build --no-cache

# Xem logs realtime
logs:
	docker compose logs -f

# Restart app container (giữ MySQL)
restart:
	docker compose restart app1 app2

# Xóa toàn bộ (bao gồm volume MySQL data)
clean:
	docker compose down -v --rmi local

# Kiểm tra trạng thái
check:
	docker compose ps

# Chạy bộ hồi quy Postman (Newman) với app đang chạy ở localhost:8080
api-test:
	docker run --rm --network host -v $(CURDIR)/digitalwallet-docs/postman:/etc/newman \
		postman/newman:6-alpine run DigitalWallet-Phase2.postman_collection.json \
		--env-var baseUrl=http://localhost:8080
