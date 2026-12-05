.PHONY: server

server:
	cargo build --release --locked -p phone-gateway
