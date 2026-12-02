package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"log"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/lviy/multica-android/tunnel/internal/relay"
)

func main() {
	if err := run(); err != nil {
		log.Fatal(err)
	}
}

func run() error {
	var cfg relay.Config
	var listen string
	var origins string
	flag.StringVar(&listen, "listen", envOr("MULTICA_RELAY_LISTEN", ":8080"), "HTTP listen address")
	flag.StringVar(&cfg.ClientToken, "client-token", os.Getenv("MULTICA_CLIENT_TOKEN"), "client bearer token")
	flag.StringVar(&cfg.BridgeSecret, "bridge-secret", os.Getenv("MULTICA_BRIDGE_SECRET"), "bridge bearer secret")
	flag.StringVar(&cfg.TunnelDomain, "tunnel-domain", os.Getenv("MULTICA_TUNNEL_DOMAIN"), "optional parent domain for subdomain tunnels")
	flag.StringVar(&origins, "allowed-origins", os.Getenv("MULTICA_ALLOWED_ORIGINS"), "comma-separated additional allowed web origins")
	flag.Parse()
	if origins != "" {
		cfg.AllowedOrigins = strings.Split(origins, ",")
	}

	relayServer, err := relay.NewServer(cfg)
	if err != nil {
		return err
	}
	defer relayServer.Close()

	httpServer := &http.Server{
		Addr:              listen,
		Handler:           relayServer,
		ReadHeaderTimeout: 10 * time.Second,
	}
	signalCtx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	serveErr := make(chan error, 1)
	go func() {
		log.Printf("relay listening on %s", listen)
		serveErr <- httpServer.ListenAndServe()
	}()

	select {
	case err := <-serveErr:
		if errors.Is(err, http.ErrServerClosed) {
			return nil
		}
		return err
	case <-signalCtx.Done():
	}

	shutdownCtx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	shutdownErr := httpServer.Shutdown(shutdownCtx)
	relayServer.Close()
	err = <-serveErr
	if shutdownErr != nil {
		return fmt.Errorf("shut down relay: %w", shutdownErr)
	}
	if err != nil && !errors.Is(err, http.ErrServerClosed) {
		return err
	}
	return nil
}

func envOr(name, fallback string) string {
	if value := os.Getenv(name); value != "" {
		return value
	}
	return fallback
}
