package tunnel_test

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"
	"github.com/lviy/multica-android/tunnel/internal/bridge"
	"github.com/lviy/multica-android/tunnel/internal/relay"
)

const (
	integrationClientToken  = "integration-client-token"
	integrationBridgeSecret = "integration-bridge-secret"
)

type integrationStack struct {
	relayURL string
	relay    *relay.Server
	client   *http.Client
	cancel   context.CancelFunc
	done     chan error
}

func TestTunnelEndToEnd(t *testing.T) {
	stack := newIntegrationStack(t)
	waitForBridge(t, stack.relayURL)

	unauthorizedClient := &http.Client{Timeout: 5 * time.Second}
	response, err := unauthorizedClient.Get(stack.relayURL + "/hello")
	if err != nil {
		t.Fatal(err)
	}
	assertIntegrationStatus(t, response, http.StatusUnauthorized)
	response.Body.Close()

	response = authenticatedGet(t, stack.client, stack.relayURL+"/hello")
	assertIntegrationStatus(t, response, http.StatusOK)
	body, err := io.ReadAll(response.Body)
	response.Body.Close()
	if err != nil {
		t.Fatal(err)
	}
	if string(body) != "hello from upstream" {
		t.Fatalf("unexpected GET response: %q", body)
	}

	response = authenticatedGet(t, stack.client, stack.relayURL+"/set-cookie")
	assertIntegrationStatus(t, response, http.StatusNoContent)
	response.Body.Close()

	request, err := http.NewRequest(http.MethodPost, stack.relayURL+"/echo", strings.NewReader("post-payload"))
	if err != nil {
		t.Fatal(err)
	}
	response, err = stack.client.Do(request)
	if err != nil {
		t.Fatal(err)
	}
	assertIntegrationStatus(t, response, http.StatusOK)
	if cookie := response.Header.Get("X-Upstream-Cookie"); !strings.Contains(cookie, "upstream_cookie=present") {
		t.Fatalf("upstream cookie was not forwarded: %q", cookie)
	}
	body, err = io.ReadAll(response.Body)
	response.Body.Close()
	if err != nil {
		t.Fatal(err)
	}
	if string(body) != "POST\npost-payload" {
		t.Fatalf("unexpected POST response: %q", body)
	}

	response = authenticatedGet(t, stack.client, stack.relayURL+"/large")
	assertIntegrationStatus(t, response, http.StatusOK)
	receivedHash := sha256.New()
	received, err := io.Copy(receivedHash, response.Body)
	response.Body.Close()
	if err != nil {
		t.Fatal(err)
	}
	if received != int64(largePayloadSize) {
		t.Fatalf("received %d bytes, want %d", received, largePayloadSize)
	}
	if !bytes.Equal(receivedHash.Sum(nil), largePayloadHash()) {
		t.Fatal("large response content changed in transit")
	}

	testWebSocket(t, stack)

	// Dropping the relay-side session must make the running bridge reconnect.
	stack.relay.CloseTunnel("")
	waitForBridge(t, stack.relayURL)
	response = authenticatedGet(t, stack.client, stack.relayURL+"/hello")
	assertIntegrationStatus(t, response, http.StatusOK)
	response.Body.Close()
}

func TestProxiedCORSHeadersAreNotDuplicated(t *testing.T) {
	stack := newIntegrationStack(t)
	waitForBridge(t, stack.relayURL)

	request, err := http.NewRequest(http.MethodGet, stack.relayURL+"/cors", nil)
	if err != nil {
		t.Fatal(err)
	}
	request.Header.Set("Origin", stack.relayURL)
	response, err := stack.client.Do(request)
	if err != nil {
		t.Fatal(err)
	}
	defer response.Body.Close()
	assertIntegrationStatus(t, response, http.StatusOK)

	for _, check := range []struct {
		header string
		want   string
	}{
		{header: "Access-Control-Allow-Origin", want: stack.relayURL},
		{header: "Access-Control-Allow-Credentials", want: "true"},
	} {
		values := response.Header.Values(check.header)
		if len(values) != 1 || values[0] != check.want {
			t.Fatalf("%s values = %q, want exactly %q", check.header, values, check.want)
		}
	}
}

func TestWebSocketRequiresAuthentication(t *testing.T) {
	stack := newIntegrationStack(t)
	waitForBridge(t, stack.relayURL)
	wsURL := integrationWebSocketURL(t, stack.relayURL)
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	conn, response, err := websocket.Dial(ctx, wsURL, &websocket.DialOptions{HTTPClient: &http.Client{Timeout: 5 * time.Second}})
	if err == nil {
		conn.CloseNow()
		t.Fatal("unauthenticated WebSocket upgrade succeeded")
	}
	if response == nil || response.StatusCode != http.StatusUnauthorized {
		t.Fatalf("unexpected unauthenticated WebSocket response: %#v, %v", response, err)
	}
	if response.Body != nil {
		response.Body.Close()
	}
}

func testWebSocket(t *testing.T, stack *integrationStack) {
	t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	conn, _, err := websocket.Dial(ctx, integrationWebSocketURL(t, stack.relayURL), &websocket.DialOptions{HTTPClient: stack.client})
	if err != nil {
		t.Fatal(err)
	}
	defer conn.CloseNow()

	messages := []struct {
		kind    websocket.MessageType
		payload []byte
	}{
		{kind: websocket.MessageText, payload: []byte("bidirectional hello")},
		{kind: websocket.MessageBinary, payload: []byte{0, 1, 2, 250}},
	}
	for _, message := range messages {
		if err := conn.Write(ctx, message.kind, message.payload); err != nil {
			t.Fatal(err)
		}
		kind, payload, err := conn.Read(ctx)
		if err != nil {
			t.Fatal(err)
		}
		if kind != message.kind || !bytes.Equal(payload, message.payload) {
			t.Fatalf("unexpected echo: type %v, payload %q", kind, payload)
		}
	}
	if err := conn.Close(websocket.StatusNormalClosure, "test complete"); err != nil {
		t.Fatal(err)
	}
}

func newIntegrationStack(t *testing.T) *integrationStack {
	t.Helper()
	largePayload := makeLargePayload()
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/hello":
			_, _ = io.WriteString(w, "hello from upstream")
		case "/cors":
			w.Header().Set("Access-Control-Allow-Origin", "https://upstream.example.com")
			w.Header().Set("Access-Control-Allow-Credentials", "true")
			_, _ = io.WriteString(w, "cors response")
		case "/set-cookie":
			http.SetCookie(w, &http.Cookie{Name: "upstream_cookie", Value: "present", Path: "/", HttpOnly: true})
			w.WriteHeader(http.StatusNoContent)
		case "/echo":
			body, err := io.ReadAll(r.Body)
			if err != nil {
				http.Error(w, err.Error(), http.StatusBadRequest)
				return
			}
			w.Header().Set("X-Upstream-Cookie", r.Header.Get("Cookie"))
			_, _ = fmt.Fprintf(w, "%s\n%s", r.Method, body)
		case "/large":
			w.Header().Set("Content-Type", "application/octet-stream")
			flusher, _ := w.(http.Flusher)
			for offset := 0; offset < len(largePayload); offset += 32 * 1024 {
				end := offset + 32*1024
				if end > len(largePayload) {
					end = len(largePayload)
				}
				if _, err := w.Write(largePayload[offset:end]); err != nil {
					return
				}
				if flusher != nil {
					flusher.Flush()
				}
			}
		case "/ws":
			conn, err := websocket.Accept(w, r, nil)
			if err != nil {
				return
			}
			defer conn.CloseNow()
			for {
				kind, payload, err := conn.Read(r.Context())
				if err != nil {
					return
				}
				if err := conn.Write(r.Context(), kind, payload); err != nil {
					return
				}
			}
		default:
			http.NotFound(w, r)
		}
	}))

	logger := log.New(io.Discard, "", 0)
	relayServer, err := relay.NewServer(relay.Config{
		ClientToken:  integrationClientToken,
		BridgeSecret: integrationBridgeSecret,
		Logger:       logger,
	})
	if err != nil {
		upstream.Close()
		t.Fatal(err)
	}
	relayHTTP := httptest.NewServer(relayServer)

	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan error, 1)
	go func() {
		done <- bridge.Run(ctx, bridge.Config{
			Name:         "Integration test",
			RelayURL:     relayHTTP.URL,
			Target:       upstream.URL,
			BridgeSecret: integrationBridgeSecret,
			ClientToken:  integrationClientToken,
			ReconnectMin: 20 * time.Millisecond,
			ReconnectMax: 100 * time.Millisecond,
			DialTimeout:  2 * time.Second,
			StableFor:    100 * time.Millisecond,
			Logger:       logger,
		})
	}()

	jar, err := cookiejar.New(nil)
	if err != nil {
		cancel()
		relayServer.Close()
		relayHTTP.Close()
		upstream.Close()
		t.Fatal(err)
	}
	stack := &integrationStack{
		relayURL: relayHTTP.URL,
		relay:    relayServer,
		client:   &http.Client{Jar: jar, Timeout: 15 * time.Second},
		cancel:   cancel,
		done:     done,
	}
	t.Cleanup(func() {
		cancel()
		relayServer.Close()
		select {
		case err := <-done:
			if err != nil {
				t.Errorf("bridge shutdown: %v", err)
			}
		case <-time.After(5 * time.Second):
			t.Error("bridge did not stop after cancellation")
		}
		relayHTTP.Close()
		upstream.Close()
	})

	request, err := http.NewRequest(http.MethodGet, relayHTTP.URL+"/_multica_relay/auth", nil)
	if err != nil {
		t.Fatal(err)
	}
	request.Header.Set("Authorization", "Bearer "+integrationClientToken)
	response, err := stack.client.Do(request)
	if err != nil {
		t.Fatal(err)
	}
	assertIntegrationStatus(t, response, http.StatusOK)
	response.Body.Close()
	return stack
}

func waitForBridge(t *testing.T, relayURL string) {
	t.Helper()
	deadline := time.Now().Add(8 * time.Second)
	var lastErr error
	for time.Now().Before(deadline) {
		request, err := http.NewRequest(http.MethodGet, relayURL+"/_multica_relay/health", nil)
		if err != nil {
			t.Fatal(err)
		}
		client := &http.Client{Timeout: time.Second}
		response, err := client.Do(request)
		if err == nil {
			var health struct {
				BridgeConnected bool `json:"bridge_connected"`
			}
			decodeErr := json.NewDecoder(response.Body).Decode(&health)
			response.Body.Close()
			if response.StatusCode == http.StatusOK && decodeErr == nil && health.BridgeConnected {
				return
			}
			lastErr = fmt.Errorf("health status %d, connected %v, decode error %v", response.StatusCode, health.BridgeConnected, decodeErr)
		} else {
			lastErr = err
		}
		time.Sleep(25 * time.Millisecond)
	}
	t.Fatalf("bridge did not connect before timeout: %v", lastErr)
}

func authenticatedGet(t *testing.T, client *http.Client, target string) *http.Response {
	t.Helper()
	request, err := http.NewRequest(http.MethodGet, target, nil)
	if err != nil {
		t.Fatal(err)
	}
	response, err := client.Do(request)
	if err != nil {
		t.Fatal(err)
	}
	return response
}

func assertIntegrationStatus(t *testing.T, response *http.Response, status int) {
	t.Helper()
	if response.StatusCode != status {
		body, _ := io.ReadAll(response.Body)
		t.Fatalf("got status %d, want %d: %s", response.StatusCode, status, body)
	}
}

func integrationWebSocketURL(t *testing.T, relayURL string) string {
	t.Helper()
	u, err := url.Parse(relayURL)
	if err != nil {
		t.Fatal(err)
	}
	u.Scheme = "ws"
	u.Path = "/ws"
	return u.String()
}

const largePayloadSize = 2 * 1024 * 1024

func makeLargePayload() []byte {
	payload := make([]byte, largePayloadSize)
	for index := range payload {
		payload[index] = byte(index % 251)
	}
	return payload
}

func largePayloadHash() []byte {
	hash := sha256.Sum256(makeLargePayload())
	return hash[:]
}
