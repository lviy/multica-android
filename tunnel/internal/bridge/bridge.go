// Package bridge maintains an outbound tunnel to a relay and forwards streams
// to a user-configured local Multica target.
package bridge

import (
	"context"
	"crypto/tls"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"

	"github.com/coder/websocket"
	"github.com/lviy/multica-android/tunnel/internal/pairing"
	"github.com/lviy/multica-android/tunnel/internal/tunnelwire"
)

// Config contains bridge connection and pairing options.
type Config struct {
	Name         string
	DirectURL    string
	RelayURL     string
	Target       string
	BridgeSecret string
	ClientToken  string
	TunnelID     string

	ReconnectMin time.Duration
	ReconnectMax time.Duration
	DialTimeout  time.Duration
	StableFor    time.Duration
	Logger       *log.Logger

	connectURL   string
	pairingRelay string
	targetURL    *url.URL
}

// Prepare validates configuration and generates a client token when omitted.
func (c *Config) Prepare() error {
	c.Name = strings.TrimSpace(c.Name)
	if c.Name == "" {
		c.Name = "Multica"
	}
	if c.BridgeSecret == "" {
		return fmt.Errorf("bridge secret is required")
	}
	if c.ClientToken == "" {
		token, err := pairing.RandomToken()
		if err != nil {
			return err
		}
		c.ClientToken = token
	}

	relay, err := url.Parse(strings.TrimSpace(c.RelayURL))
	if err != nil || relay.Host == "" || relay.User != nil || relay.RawQuery != "" || relay.Fragment != "" || (relay.Path != "" && relay.Path != "/") {
		return fmt.Errorf("relay URL must be an absolute HTTP(S) or WS(S) URL without a path, query, or fragment")
	}
	connect := *relay
	switch relay.Scheme {
	case "http", "ws":
		connect.Scheme = "ws"
		c.pairingRelay = "http://" + relay.Host
	case "https", "wss":
		connect.Scheme = "wss"
		c.pairingRelay = "https://" + relay.Host
	default:
		return fmt.Errorf("relay URL scheme must be http, https, ws, or wss")
	}
	connect.Path = "/_multica_relay/connect"
	if c.TunnelID != "" {
		if !validTunnelID(c.TunnelID) {
			return fmt.Errorf("invalid tunnel ID")
		}
		query := connect.Query()
		query.Set("tunnel_id", c.TunnelID)
		connect.RawQuery = query.Encode()
	}
	c.connectURL = connect.String()
	c.RelayURL = c.pairingRelay

	if c.DirectURL != "" {
		direct, err := url.Parse(strings.TrimSpace(c.DirectURL))
		if err != nil || direct.Host == "" || direct.User != nil || (direct.Scheme != "http" && direct.Scheme != "https") {
			return fmt.Errorf("direct URL must be an absolute HTTP(S) URL")
		}
		c.DirectURL = direct.String()
	}

	target, err := url.Parse(strings.TrimSpace(c.Target))
	if err != nil || target.Host == "" || target.User != nil || target.RawQuery != "" || target.Fragment != "" || (target.Path != "" && target.Path != "/") {
		return fmt.Errorf("target must be an absolute HTTP(S) URL without a path, query, or fragment")
	}
	if target.Scheme != "http" && target.Scheme != "https" {
		return fmt.Errorf("target URL scheme must be http or https")
	}
	c.Target = target.String()
	c.targetURL = target

	if c.ReconnectMin == 0 {
		c.ReconnectMin = 500 * time.Millisecond
	}
	if c.ReconnectMax == 0 {
		c.ReconnectMax = 30 * time.Second
	}
	if c.DialTimeout == 0 {
		c.DialTimeout = 15 * time.Second
	}
	if c.StableFor == 0 {
		c.StableFor = 30 * time.Second
	}
	if c.ReconnectMin < 0 || c.ReconnectMax < c.ReconnectMin || c.DialTimeout < 0 || c.StableFor < 0 {
		return fmt.Errorf("invalid reconnect or dial timing configuration")
	}
	if c.Logger == nil {
		c.Logger = log.Default()
	}
	return nil
}

// PairingURI returns the Smart Auto pairing URI for this configuration.
func (c Config) PairingURI() (string, error) {
	if c.pairingRelay == "" || c.ClientToken == "" {
		return "", fmt.Errorf("bridge configuration is not prepared")
	}
	return pairing.URI(c.Name, c.DirectURL, c.pairingRelay, c.ClientToken)
}

// Run maintains the relay connection until ctx is canceled.
func Run(ctx context.Context, cfg Config) error {
	if err := cfg.Prepare(); err != nil {
		return err
	}
	backoff := cfg.ReconnectMin
	for {
		if ctx.Err() != nil {
			return nil
		}
		started := time.Now()
		err := cfg.runOnce(ctx)
		if ctx.Err() != nil {
			return nil
		}
		if err != nil {
			cfg.Logger.Printf("bridge connection ended: %v", err)
		}
		if time.Since(started) >= cfg.StableFor {
			backoff = cfg.ReconnectMin
		}
		cfg.Logger.Printf("reconnecting in %s", backoff)
		timer := time.NewTimer(backoff)
		select {
		case <-ctx.Done():
			timer.Stop()
			return nil
		case <-timer.C:
		}
		backoff *= 2
		if backoff > cfg.ReconnectMax {
			backoff = cfg.ReconnectMax
		}
	}
}

func (c Config) runOnce(ctx context.Context) error {
	dialCtx, cancelDial := context.WithTimeout(ctx, c.DialTimeout)
	header := http.Header{}
	header.Set("Authorization", "Bearer "+c.BridgeSecret)
	ws, response, err := websocket.Dial(dialCtx, c.connectURL, &websocket.DialOptions{HTTPHeader: header})
	cancelDial()
	if err != nil {
		if response != nil && response.Body != nil {
			_ = response.Body.Close()
		}
		return fmt.Errorf("dial relay: %w", err)
	}
	defer ws.CloseNow()

	sessionCtx, cancelSession := context.WithCancel(ctx)
	session, err := tunnelwire.NewClient(sessionCtx, ws)
	if err != nil {
		cancelSession()
		return fmt.Errorf("create tunnel session: %w", err)
	}
	c.Logger.Printf("bridge connected")

	watchStop := make(chan struct{})
	go func() {
		select {
		case <-ctx.Done():
			_ = session.Close()
		case <-watchStop:
		}
	}()

	var handlers sync.WaitGroup
	for {
		stream, acceptErr := session.AcceptStream()
		if acceptErr != nil {
			cancelSession()
			_ = session.Close()
			close(watchStop)
			handlers.Wait()
			return fmt.Errorf("accept tunnel stream: %w", acceptErr)
		}
		handlers.Add(1)
		go func() {
			defer handlers.Done()
			c.handleStream(sessionCtx, stream)
		}()
	}
}

func (c Config) handleStream(ctx context.Context, stream net.Conn) {
	defer stream.Close()
	target, err := c.dialTarget(ctx)
	if err != nil {
		c.Logger.Printf("connect to target: %v", err)
		return
	}
	defer target.Close()
	proxyBidirectional(stream, target)
}

func (c Config) dialTarget(ctx context.Context) (net.Conn, error) {
	hostname := c.targetURL.Hostname()
	port := c.targetURL.Port()
	if port == "" {
		if c.targetURL.Scheme == "https" {
			port = "443"
		} else {
			port = "80"
		}
	}
	dialer := &net.Dialer{Timeout: c.DialTimeout}
	address := net.JoinHostPort(hostname, port)
	if c.targetURL.Scheme == "https" {
		tlsDialer := &tls.Dialer{
			NetDialer: dialer,
			Config: &tls.Config{
				ServerName: hostname,
				MinVersion: tls.VersionTLS12,
			},
		}
		return tlsDialer.DialContext(ctx, "tcp", address)
	}
	return dialer.DialContext(ctx, "tcp", address)
}

func proxyBidirectional(a, b net.Conn) {
	done := make(chan struct{}, 2)
	go func() {
		if _, err := io.Copy(a, b); err != nil {
			_ = a.Close()
			_ = b.Close()
		} else {
			closeWrite(a)
		}
		done <- struct{}{}
	}()
	go func() {
		if _, err := io.Copy(b, a); err != nil {
			_ = a.Close()
			_ = b.Close()
		} else {
			closeWrite(b)
		}
		done <- struct{}{}
	}()
	<-done
	<-done
}

func closeWrite(conn net.Conn) {
	if writer, ok := conn.(interface{ CloseWrite() error }); ok {
		_ = writer.CloseWrite()
		return
	}
	_ = conn.Close()
}

func validTunnelID(id string) bool {
	if len(id) == 0 || len(id) > 63 || id[0] == '-' || id[len(id)-1] == '-' {
		return false
	}
	for _, char := range id {
		if (char < 'a' || char > 'z') && (char < '0' || char > '9') && char != '-' {
			return false
		}
	}
	return true
}
