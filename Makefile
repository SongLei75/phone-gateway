.PHONY: server android

server:
	cargo build --release --locked -p phone-gateway

android:
	cargo ndk -t arm64-v8a -o platforms/android/app/src/main/jniLibs build --release --locked -p phone-gateway-core
	./platforms/android/build-apk.sh
