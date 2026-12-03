PREFIX ?= /usr/local

.PHONY: build install test clean

build:
	./gradlew nativeCompile --no-daemon

install: build
	install -d "$(PREFIX)/bin"
	install -m 755 build/native/nativeCompile/konvey "$(PREFIX)/bin/konvey"

test:
	./gradlew test --no-daemon

clean:
	./gradlew clean --no-daemon
