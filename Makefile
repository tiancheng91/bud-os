DEVICE ?= generic
export DEVICE
.PHONY: all test bind prepare apk tools probe jvm
all: test apk
tools:
	cd agent && go install golang.org/x/mobile/cmd/gomobile golang.org/x/mobile/cmd/gobind && gomobile init
test:
	./scripts/test.sh
prepare:
	./scripts/prepare.sh
bind: tools
	BASELINE=1 ./scripts/bind.sh
apk: prepare bind
	./scripts/apk.sh
jvm: bind
	./scripts/jvm.sh
probe:
	./scripts/probe.sh
