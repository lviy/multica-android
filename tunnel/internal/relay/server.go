// Package relay serves the public HTTPS/WSS side of a Multica reverse tunnel.
package relay

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"strings"
	"sync"
	"time"

	"github.com/coder/websocket"
	"github.com/lviy/multica-android/tunnel/internal/tunnelwire"
)

const (
	defaultTunnelID   = "default"
	sessionCookieName = "multica_relay_session"
	maxAuthBodySize   = 4096
)

// Config contains relay secrets and routing options. Secrets are never logged.
type Config struct {
	ClientToken    string
	BridgeSecret   string
	TunnelDomain   string
	AllowedOrigins []string
	SessionTTL     time.Duration
	Logger         *log.Logger
}

// Server routes authenticated requests through connected bridges.
type Server struct {
	cfg            Config
	hub            *tunnelHub
	sessions       *authSessions
	allowedOrigins map[string]struct{}
	transport      *http.Transport
	proxy          *httputil.ReverseProxy
	handler        http.Handler
}

// NewServer validates cfg and constructs a relay handler.
func NewServer(cfg Config) (*Server, error) {
	if cfg.ClientToken == "" {
		return nil, fmt.Errorf("client token is required")
	}
	if cfg.BridgeSecret == "" {
		return nil, fmt.Errorf("bridge secret is required")
	}
	if cfg.SessionTTL == 0 {
		cfg.SessionTTL = 24 * time.Hour
	}
	if cfg.SessionTTL < 0 {
		return nil, fmt.Errorf("session TTL must be positive")
	}
	if cfg.Logger == nil {
		cfg.Logger = log.Default()
	}
	cfg.TunnelDomain = strings.ToLower(strings.TrimSuffix(strings.TrimSpace(cfg.TunnelDomain), "."))
	if strings.ContainsAny(cfg.TunnelDomain, "/:@") {
		return nil, fmt.Errorf("tunnel domain must be a DNS name without a port")
	}

	allowedOrigins := make(map[string]struct{}, len(cfg.AllowedOrigins))
	for _, raw := range cfg.AllowedOrigins {
		raw = strings.TrimSpace(raw)
		if raw == "" {
			continue
		}
		u, err := url.Parse(raw)
		if err != nil || u.Host == "" || (u.Scheme != "http" && u.Scheme != "https") || u.User != nil || u.RawQuery != "" || u.Fragment != "" || (u.Path != "" && u.Path != "/") {
			return nil, fmt.Errorf("invalid allowed origin %q", raw)
		}
		allowedOrigins[strings.TrimSuffix(strings.ToLower(raw), "/")] = struct{}{}
	}

	s := &Server{
		cfg:            cfg,
		hub:            newTunnelHub(),
		sessions:       newAuthSessions(),
		allowedOrigins: allowedOrigins,
	}

	s.transport = &http.Transport{
		DisableKeepAlives:      true, // Keep streams isolated between subdomain tunnels.
		DisableCompression:     true,
		MaxResponseHeaderBytes: 1 << 20,
		DialContext: func(ctx context.Context, _, _ string) (net.Conn, error) {
			id, _ := ctx.Value(tunnelIDContextKey{}).(string)
			return s.hub.open(ctx, id)
		},
	}
	s.proxy = &httputil.ReverseProxy{
		Rewrite: func(pr *httputil.ProxyRequest) {
			// The transport ignores this placeholder and opens a yamux stream instead.
			pr.Out.URL.Scheme = "http"
			pr.Out.URL.Host = "tunnel"
			pr.Out.Host = pr.In.Host
			setForwardedHeaders(pr)
		},
		Transport:     s.transport,
		FlushInterval: 100 * time.Millisecond,
		ModifyResponse: func(res *http.Response) error {
			if res.Request != nil && res.Request.Header.Get("Origin") != "" {
				// originMiddleware emits the canonical pair; do not append upstream copies.
				res.Header.Del("Access-Control-Allow-Origin")
				res.Header.Del("Access-Control-Allow-Credentials")
			}
			return nil
		},
		ErrorHandler: func(w http.ResponseWriter, _ *http.Request, err error) {
			status := http.StatusBadGateway
			if errors.Is(err, errBridgeUnavailable) {
				status = http.StatusServiceUnavailable
			}
			s.cfg.Logger.Printf("tunnel request failed: %v", err)
			http.Error(w, http.StatusText(status), status)
		},
	}

	mux := http.NewServeMux()
	mux.HandleFunc("/_multica_relay/auth", s.handleAuth)
	mux.HandleFunc("/_multica_relay/health", s.handleHealth)
	mux.HandleFunc("/_multica_relay/connect", s.handleConnect)
	mux.HandleFunc("/", s.handleProxy)
	s.handler = s.originMiddleware(mux)
	return s, nil
}

// ServeHTTP implements http.Handler.
func (s *Server) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	s.handler.ServeHTTP(w, r)
}

// Close disconnects all bridges and releases idle transport resources.
func (s *Server) Close() {
	s.hub.closeAll()
	s.transport.CloseIdleConnections()
}

// CloseTunnel forcibly disconnects one bridge. It is also useful for recovery tests.
func (s *Server) CloseTunnel(id string) {
	if id == "" {
		id = defaultTunnelID
	}
	s.hub.close(id)
}

func (s *Server) handleAuth(w http.ResponseWriter, r *http.Request) {
	id, err := s.tunnelID(r, false)
	if err != nil {
		http.Error(w, err.Error(), http.StatusNotFound)
		return
	}

	var token string
	switch r.Method {
	case http.MethodGet:
		token = bearerToken(r.Header.Get("Authorization"))
	case http.MethodPost:
		r.Body = http.MaxBytesReader(w, r.Body, maxAuthBodySize)
		decoder := json.NewDecoder(r.Body)
		decoder.DisallowUnknownFields()
		var body struct {
			Token string `json:"token"`
		}
		if err := decoder.Decode(&body); err != nil {
			http.Error(w, "invalid JSON body", http.StatusBadRequest)
			return
		}
		token = body.Token
	default:
		w.Header().Set("Allow", "GET, POST")
		http.Error(w, http.StatusText(http.StatusMethodNotAllowed), http.StatusMethodNotAllowed)
		return
	}
	if !constantTimeEqual(token, s.cfg.ClientToken) {
		s.rejectClient(w)
		return
	}

	value, err := randomSessionID()
	if err != nil {
		http.Error(w, http.StatusText(http.StatusInternalServerError), http.StatusInternalServerError)
		return
	}
	s.sessions.put(value, id, time.Now().Add(s.cfg.SessionTTL))
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookieName,
		Value:    value,
		Path:     "/",
		HttpOnly: true,
		Secure:   externalScheme(r) == "https",
		SameSite: http.SameSiteLaxMode,
	})
	w.Header().Set("Cache-Control", "no-store")
	if r.URL.Query().Get("redirect") == "1" {
		http.Redirect(w, r, "/", http.StatusFound)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok"})
}

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		w.Header().Set("Allow", http.MethodGet)
		http.Error(w, http.StatusText(http.StatusMethodNotAllowed), http.StatusMethodNotAllowed)
		return
	}
	id, err := s.tunnelID(r, false)
	if err != nil {
		http.Error(w, err.Error(), http.StatusNotFound)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"status":           "ok",
		"bridge_connected": s.hub.connected(id),
	})
}

func (s *Server) handleConnect(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		w.Header().Set("Allow", http.MethodGet)
		http.Error(w, http.StatusText(http.StatusMethodNotAllowed), http.StatusMethodNotAllowed)
		return
	}
	id, err := s.tunnelID(r, true)
	if err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	if !constantTimeEqual(bearerToken(r.Header.Get("Authorization")), s.cfg.BridgeSecret) {
		w.Header().Set("WWW-Authenticate", "Bearer")
		http.Error(w, http.StatusText(http.StatusUnauthorized), http.StatusUnauthorized)
		return
	}

	// The outer middleware performs exact same-origin/configured-origin checks.
	ws, err := websocket.Accept(w, r, &websocket.AcceptOptions{InsecureSkipVerify: true})
	if err != nil {
		return
	}
	defer ws.CloseNow()
	session, err := tunnelwire.NewServer(r.Context(), ws)
	if err != nil {
		s.cfg.Logger.Printf("create tunnel session: %v", err)
		return
	}
	s.hub.put(id, session)
	s.cfg.Logger.Printf("bridge connected for tunnel %q", id)
	defer func() {
		s.hub.remove(id, session)
		_ = session.Close()
		s.cfg.Logger.Printf("bridge disconnected for tunnel %q", id)
	}()
	<-session.CloseChan()
}

func (s *Server) handleProxy(w http.ResponseWriter, r *http.Request) {
	if r.URL.Path == "/_multica_relay" || strings.HasPrefix(r.URL.Path, "/_multica_relay/") {
		http.NotFound(w, r)
		return
	}
	id, err := s.tunnelID(r, false)
	if err != nil {
		http.Error(w, err.Error(), http.StatusNotFound)
		return
	}
	if !s.clientAuthorized(r, id) {
		s.rejectClient(w)
		return
	}
	ctx := context.WithValue(r.Context(), tunnelIDContextKey{}, id)
	s.proxy.ServeHTTP(w, r.WithContext(ctx))
}

func (s *Server) clientAuthorized(r *http.Request, tunnelID string) bool {
	if constantTimeEqual(bearerToken(r.Header.Get("Authorization")), s.cfg.ClientToken) {
		return true
	}
	cookie, err := r.Cookie(sessionCookieName)
	return err == nil && s.sessions.valid(cookie.Value, tunnelID)
}

func (s *Server) rejectClient(w http.ResponseWriter) {
	w.Header().Set("WWW-Authenticate", "Bearer")
	http.Error(w, http.StatusText(http.StatusUnauthorized), http.StatusUnauthorized)
}

func (s *Server) tunnelID(r *http.Request, allowQuery bool) (string, error) {
	queryID := r.URL.Query().Get("tunnel_id")
	if s.cfg.TunnelDomain == "" {
		if allowQuery && queryID != "" && queryID != defaultTunnelID {
			return "", fmt.Errorf("tunnel ID requires subdomain mode")
		}
		return defaultTunnelID, nil
	}

	host := hostWithoutPort(r.Host)
	domain := s.cfg.TunnelDomain
	if host == domain {
		if allowQuery && validTunnelID(queryID) {
			return queryID, nil
		}
		return "", fmt.Errorf("a tunnel subdomain is required")
	}
	suffix := "." + domain
	if !strings.HasSuffix(host, suffix) {
		return "", fmt.Errorf("host is outside the tunnel domain")
	}
	id := strings.TrimSuffix(host, suffix)
	if !validTunnelID(id) || (queryID != "" && queryID != id) {
		return "", fmt.Errorf("invalid tunnel subdomain")
	}
	return id, nil
}

func validTunnelID(id string) bool {
	if len(id) == 0 || len(id) > 63 || id[0] == '-' || id[len(id)-1] == '-' {
		return false
	}
	for _, c := range id {
		if (c < 'a' || c > 'z') && (c < '0' || c > '9') && c != '-' {
			return false
		}
	}
	return true
}

func hostWithoutPort(hostport string) string {
	hostport = strings.ToLower(strings.TrimSpace(hostport))
	if host, _, err := net.SplitHostPort(hostport); err == nil {
		return strings.Trim(host, "[]")
	}
	return strings.Trim(hostport, "[]")
}

func constantTimeEqual(got, want string) bool {
	gotHash := sha256.Sum256([]byte(got))
	wantHash := sha256.Sum256([]byte(want))
	return subtle.ConstantTimeCompare(gotHash[:], wantHash[:]) == 1
}

func bearerToken(header string) string {
	parts := strings.Fields(header)
	if len(parts) != 2 || !strings.EqualFold(parts[0], "Bearer") {
		return ""
	}
	return parts[1]
}

func randomSessionID() (string, error) {
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(buf), nil
}

func externalScheme(r *http.Request) string {
	if r.TLS != nil {
		return "https"
	}
	if proto := strings.ToLower(strings.TrimSpace(strings.Split(r.Header.Get("X-Forwarded-Proto"), ",")[0])); proto == "https" || proto == "http" {
		return proto
	}
	return "http"
}

type tunnelIDContextKey struct{}

func setForwardedHeaders(pr *httputil.ProxyRequest) {
	if host, _, err := net.SplitHostPort(pr.In.RemoteAddr); err == nil && host != "" {
		if prior := pr.In.Header.Get("X-Forwarded-For"); prior != "" {
			host = prior + ", " + host
		}
		pr.Out.Header.Set("X-Forwarded-For", host)
	}
	pr.Out.Header.Set("X-Forwarded-Host", pr.In.Host)
	pr.Out.Header.Set("X-Forwarded-Proto", externalScheme(pr.In))
}

func (s *Server) originMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		origin := r.Header.Get("Origin")
		if origin == "" {
			next.ServeHTTP(w, r)
			return
		}
		if !s.originAllowed(r, origin) {
			http.Error(w, "origin is not allowed", http.StatusForbidden)
			return
		}
		w.Header().Set("Access-Control-Allow-Origin", origin)
		w.Header().Add("Vary", "Origin")
		w.Header().Set("Access-Control-Allow-Credentials", "true")
		if r.Method == http.MethodOptions && r.Header.Get("Access-Control-Request-Method") != "" {
			w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS")
			if headers := r.Header.Get("Access-Control-Request-Headers"); headers != "" {
				w.Header().Set("Access-Control-Allow-Headers", headers)
			}
			w.WriteHeader(http.StatusNoContent)
			return
		}
		next.ServeHTTP(w, r)
	})
}

func (s *Server) originAllowed(r *http.Request, origin string) bool {
	if _, ok := s.allowedOrigins[strings.TrimSuffix(strings.ToLower(origin), "/")]; ok {
		return true
	}
	u, err := url.Parse(origin)
	if err != nil || u.Host == "" || u.User != nil || u.RawQuery != "" || u.Fragment != "" || (u.Path != "" && u.Path != "/") {
		return false
	}
	return u.Scheme == externalScheme(r) && strings.EqualFold(u.Host, r.Host)
}

type authSession struct {
	tunnelID string
	expires  time.Time
}

type authSessions struct {
	mu      sync.Mutex
	entries map[string]authSession
}

func newAuthSessions() *authSessions {
	return &authSessions{entries: make(map[string]authSession)}
}

func (s *authSessions) put(value, tunnelID string, expires time.Time) {
	now := time.Now()
	s.mu.Lock()
	for key, session := range s.entries {
		if now.After(session.expires) {
			delete(s.entries, key)
		}
	}
	s.entries[value] = authSession{tunnelID: tunnelID, expires: expires}
	s.mu.Unlock()
}

func (s *authSessions) valid(value, tunnelID string) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	session, ok := s.entries[value]
	if !ok {
		return false
	}
	if time.Now().After(session.expires) {
		delete(s.entries, value)
		return false
	}
	return session.tunnelID == tunnelID
}

func writeJSON(w http.ResponseWriter, status int, value any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(value)
}
