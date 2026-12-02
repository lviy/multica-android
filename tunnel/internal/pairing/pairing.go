// Package pairing builds and prints Multica pairing URIs.
package pairing

import (
	"crypto/rand"
	"encoding/base64"
	"fmt"
	"io"
	"net/url"
	"strings"

	"github.com/skip2/go-qrcode"
)

// RandomToken returns a URL-safe token with 256 bits of entropy.
func RandomToken() (string, error) {
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", fmt.Errorf("generate random token: %w", err)
	}
	return base64.RawURLEncoding.EncodeToString(buf), nil
}

// URI builds a multica://connect URI. Empty direct URLs are omitted.
func URI(name, direct, relay, token string) (string, error) {
	if strings.TrimSpace(name) == "" {
		return "", fmt.Errorf("pairing name is required")
	}
	if relay == "" {
		return "", fmt.Errorf("pairing relay URL is required")
	}
	if token == "" {
		return "", fmt.Errorf("pairing client token is required")
	}

	query := []string{"name=" + url.QueryEscape(name)}
	if direct != "" {
		query = append(query, "direct="+url.QueryEscape(direct))
	}
	query = append(query,
		"relay="+url.QueryEscape(relay),
		"token="+url.QueryEscape(token),
	)

	u := &url.URL{Scheme: "multica", Host: "connect", RawQuery: strings.Join(query, "&")}
	return u.String(), nil
}

// WriteQR writes a scannable terminal QR code containing value.
func WriteQR(w io.Writer, value string) error {
	qr, err := qrcode.New(value, qrcode.Medium)
	if err != nil {
		return fmt.Errorf("generate pairing QR code: %w", err)
	}
	if _, err := fmt.Fprint(w, qr.ToSmallString(false)); err != nil {
		return fmt.Errorf("write pairing QR code: %w", err)
	}
	return nil
}
