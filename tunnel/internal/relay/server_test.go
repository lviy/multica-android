package relay

import (
	"bytes"
	"encoding/json"
	"io"
	"log"
	"net/http"
	"net/http/httptest"
	"testing"
)

const (
	testClientToken  = "test-client-token"
	testBridgeSecret = "test-bridge-secret"
)

func TestAuthBootstrapAndSession(t *testing.T) {
	for _, tlsServer := range []bool{false, true} {
		t.Run(map[bool]string{false: "http", true: "https"}[tlsServer], func(t *testing.T) {
			server, err := NewServer(Config{
				ClientToken:  testClientToken,
				BridgeSecret: testBridgeSecret,
				Logger:       log.New(io.Discard, "", 0),
			})
			if err != nil {
				t.Fatal(err)
			}
			defer server.Close()

			var httpServer *httptest.Server
			if tlsServer {
				httpServer = httptest.NewTLSServer(server)
			} else {
				httpServer = httptest.NewServer(server)
			}
			defer httpServer.Close()
			client := httpServer.Client()
			client.CheckRedirect = func(_ *http.Request, _ []*http.Request) error { return http.ErrUseLastResponse }

			response := doRequest(t, client, http.MethodGet, httpServer.URL+"/", "", nil)
			assertStatus(t, response, http.StatusUnauthorized)

			response = doRequest(t, client, http.MethodGet, httpServer.URL+"/_multica_relay/health", "", nil)
			assertStatus(t, response, http.StatusOK)
			var health struct {
				Status          string `json:"status"`
				BridgeConnected bool   `json:"bridge_connected"`
			}
			if err := json.NewDecoder(response.Body).Decode(&health); err != nil {
				t.Fatal(err)
			}
			response.Body.Close()
			if health.Status != "ok" || health.BridgeConnected {
				t.Fatalf("unexpected health response: %#v", health)
			}

			response = doRequest(t, client, http.MethodGet, httpServer.URL+"/_multica_relay/auth", "wrong-token", nil)
			assertStatus(t, response, http.StatusUnauthorized)

			response = doRequest(t, client, http.MethodGet, httpServer.URL+"/_multica_relay/auth?redirect=1", testClientToken, nil)
			assertStatus(t, response, http.StatusFound)
			if location := response.Header.Get("Location"); location != "/" {
				t.Fatalf("unexpected redirect: %q", location)
			}
			cookies := response.Cookies()
			response.Body.Close()
			if len(cookies) != 1 {
				t.Fatalf("got %d cookies, want one", len(cookies))
			}
			cookie := cookies[0]
			if cookie.Name != sessionCookieName || !cookie.HttpOnly || cookie.Path != "/" || cookie.SameSite != http.SameSiteLaxMode || cookie.Secure != tlsServer {
				t.Fatalf("unexpected session cookie: %#v", cookie)
			}

			request, err := http.NewRequest(http.MethodGet, httpServer.URL+"/", nil)
			if err != nil {
				t.Fatal(err)
			}
			request.AddCookie(cookie)
			response, err = client.Do(request)
			if err != nil {
				t.Fatal(err)
			}
			assertStatus(t, response, http.StatusServiceUnavailable)
			response.Body.Close()

			response = doRequest(t, client, http.MethodPost, httpServer.URL+"/_multica_relay/auth", "", bytes.NewBufferString(`{"token":"`+testClientToken+`"}`))
			assertStatus(t, response, http.StatusOK)
			response.Body.Close()
		})
	}
}

func TestBearerAndConnectAuthentication(t *testing.T) {
	server, err := NewServer(Config{ClientToken: testClientToken, BridgeSecret: testBridgeSecret, Logger: log.New(io.Discard, "", 0)})
	if err != nil {
		t.Fatal(err)
	}
	defer server.Close()
	httpServer := httptest.NewServer(server)
	defer httpServer.Close()

	response := doRequest(t, httpServer.Client(), http.MethodGet, httpServer.URL+"/", testClientToken, nil)
	assertStatus(t, response, http.StatusServiceUnavailable)
	response.Body.Close()

	response = doRequest(t, httpServer.Client(), http.MethodGet, httpServer.URL+"/_multica_relay/connect", testClientToken, nil)
	assertStatus(t, response, http.StatusUnauthorized)
	response.Body.Close()

	response = doRequest(t, httpServer.Client(), http.MethodPost, httpServer.URL+"/_multica_relay/auth", "", bytes.NewBufferString(`{"token":"wrong"}`))
	assertStatus(t, response, http.StatusUnauthorized)
	response.Body.Close()
}

func TestSubdomainTunnelID(t *testing.T) {
	server, err := NewServer(Config{ClientToken: testClientToken, BridgeSecret: testBridgeSecret, TunnelDomain: "relay.example.com", Logger: log.New(io.Discard, "", 0)})
	if err != nil {
		t.Fatal(err)
	}
	defer server.Close()

	request := httptest.NewRequest(http.MethodGet, "http://desk.relay.example.com/_multica_relay/health", nil)
	id, err := server.tunnelID(request, false)
	if err != nil || id != "desk" {
		t.Fatalf("got tunnel %q, %v", id, err)
	}
	request = httptest.NewRequest(http.MethodGet, "http://relay.example.com/_multica_relay/connect?tunnel_id=desk", nil)
	id, err = server.tunnelID(request, true)
	if err != nil || id != "desk" {
		t.Fatalf("got query tunnel %q, %v", id, err)
	}
	request = httptest.NewRequest(http.MethodGet, "http://relay.example.com/_multica_relay/health", nil)
	if _, err := server.tunnelID(request, false); err == nil {
		t.Fatal("base domain was accepted without a tunnel ID")
	}
}

func TestOriginPolicy(t *testing.T) {
	server, err := NewServer(Config{
		ClientToken:    testClientToken,
		BridgeSecret:   testBridgeSecret,
		AllowedOrigins: []string{"https://allowed.example.com"},
		Logger:         log.New(io.Discard, "", 0),
	})
	if err != nil {
		t.Fatal(err)
	}
	defer server.Close()

	request := httptest.NewRequest(http.MethodGet, "https://relay.example.com/_multica_relay/health", nil)
	request.Header.Set("Origin", "https://denied.example.com")
	response := httptest.NewRecorder()
	server.ServeHTTP(response, request)
	if response.Code != http.StatusForbidden {
		t.Fatalf("got status %d, want 403", response.Code)
	}

	request = httptest.NewRequest(http.MethodOptions, "https://relay.example.com/api/resource", nil)
	request.Header.Set("Origin", "https://allowed.example.com")
	request.Header.Set("Access-Control-Request-Method", http.MethodGet)
	response = httptest.NewRecorder()
	server.ServeHTTP(response, request)
	if response.Code != http.StatusNoContent || response.Header().Get("Access-Control-Allow-Origin") != "https://allowed.example.com" {
		t.Fatalf("unexpected preflight response: %d, %#v", response.Code, response.Header())
	}
}

func doRequest(t *testing.T, client *http.Client, method, target, token string, body io.Reader) *http.Response {
	t.Helper()
	request, err := http.NewRequest(method, target, body)
	if err != nil {
		t.Fatal(err)
	}
	if token != "" {
		request.Header.Set("Authorization", "Bearer "+token)
	}
	if body != nil {
		request.Header.Set("Content-Type", "application/json")
	}
	response, err := client.Do(request)
	if err != nil {
		t.Fatal(err)
	}
	return response
}

func assertStatus(t *testing.T, response *http.Response, status int) {
	t.Helper()
	if response.StatusCode != status {
		content, _ := io.ReadAll(response.Body)
		t.Fatalf("got status %d, want %d: %s", response.StatusCode, status, content)
	}
}
