package bridge

import (
	"net/url"
	"strings"
	"testing"
)

func TestPrepareAndPairingURI(t *testing.T) {
	cfg := Config{
		Name:         "Desk",
		DirectURL:    "https://direct.example.com",
		RelayURL:     "wss://relay.example.com",
		Target:       "http://target.example.com:3000",
		BridgeSecret: "bridge-secret",
		TunnelID:     "desk",
	}
	if err := cfg.Prepare(); err != nil {
		t.Fatal(err)
	}
	if cfg.ClientToken == "" {
		t.Fatal("client token was not generated")
	}
	if cfg.RelayURL != "https://relay.example.com" {
		t.Fatalf("unexpected external relay URL: %q", cfg.RelayURL)
	}
	connect, err := url.Parse(cfg.connectURL)
	if err != nil {
		t.Fatal(err)
	}
	if connect.Scheme != "wss" || connect.Path != "/_multica_relay/connect" || connect.Query().Get("tunnel_id") != "desk" {
		t.Fatalf("unexpected connect URL: %q", cfg.connectURL)
	}
	uri, err := cfg.PairingURI()
	if err != nil {
		t.Fatal(err)
	}
	parsed, err := url.Parse(uri)
	if err != nil {
		t.Fatal(err)
	}
	if parsed.Query().Get("relay") != "https://relay.example.com" || parsed.Query().Get("token") != cfg.ClientToken {
		t.Fatalf("unexpected pairing URI: %q", uri)
	}
}

func TestPrepareRejectsInvalidTargets(t *testing.T) {
	for _, target := range []string{"", "https://target.example.com/base", "target.example.com:3000"} {
		cfg := Config{RelayURL: "https://relay.example.com", Target: target, BridgeSecret: "bridge-secret"}
		if err := cfg.Prepare(); err == nil {
			t.Fatalf("target %q was accepted", target)
		}
	}
}

func TestTunnelIDValidation(t *testing.T) {
	for _, valid := range []string{"desk", "desk-2", "a"} {
		if !validTunnelID(valid) {
			t.Errorf("%q should be valid", valid)
		}
	}
	for _, invalid := range []string{"", "Desk", "desk.example", "-desk", "desk-", strings.Repeat("a", 64)} {
		if validTunnelID(invalid) {
			t.Errorf("%q should be invalid", invalid)
		}
	}
}
