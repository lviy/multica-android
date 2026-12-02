package pairing

import (
	"bytes"
	"encoding/base64"
	"net/url"
	"strings"
	"testing"
)

func TestURI(t *testing.T) {
	raw, err := URI("Desk Phone", "https://direct.example.com/base", "https://relay.example.com", "secret-token")
	if err != nil {
		t.Fatal(err)
	}
	if !strings.HasPrefix(raw, "multica://connect?name=Desk+Phone&direct=") {
		t.Fatalf("unexpected pairing URI: %q", raw)
	}
	u, err := url.Parse(raw)
	if err != nil {
		t.Fatal(err)
	}
	if u.Scheme != "multica" || u.Host != "connect" {
		t.Fatalf("unexpected URI destination: %q", raw)
	}
	query := u.Query()
	if query.Get("name") != "Desk Phone" || query.Get("direct") != "https://direct.example.com/base" || query.Get("relay") != "https://relay.example.com" || query.Get("token") != "secret-token" {
		t.Fatalf("unexpected query values: %#v", query)
	}
}

func TestURIOmitsDirect(t *testing.T) {
	raw, err := URI("Desk", "", "https://relay.example.com", "token")
	if err != nil {
		t.Fatal(err)
	}
	u, err := url.Parse(raw)
	if err != nil {
		t.Fatal(err)
	}
	if _, present := u.Query()["direct"]; present {
		t.Fatalf("empty direct URL was included: %q", raw)
	}
}

func TestRandomToken(t *testing.T) {
	first, err := RandomToken()
	if err != nil {
		t.Fatal(err)
	}
	second, err := RandomToken()
	if err != nil {
		t.Fatal(err)
	}
	if first == second {
		t.Fatal("random tokens should differ")
	}
	decoded, err := base64.RawURLEncoding.DecodeString(first)
	if err != nil {
		t.Fatal(err)
	}
	if len(decoded) != 32 {
		t.Fatalf("token has %d bytes, want 32", len(decoded))
	}
}

func TestWriteQR(t *testing.T) {
	var output bytes.Buffer
	if err := WriteQR(&output, "multica://connect?name=Desk&relay=https%3A%2F%2Frelay.example.com&token=token"); err != nil {
		t.Fatal(err)
	}
	if output.Len() < 100 {
		t.Fatalf("QR output is unexpectedly short: %d bytes", output.Len())
	}
}
