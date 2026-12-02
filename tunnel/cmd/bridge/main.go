package main

import (
	"context"
	"flag"
	"fmt"
	"log"
	"os"
	"os/signal"
	"syscall"

	"github.com/lviy/multica-android/tunnel/internal/bridge"
	"github.com/lviy/multica-android/tunnel/internal/pairing"
)

func main() {
	if err := run(); err != nil {
		log.Fatal(err)
	}
}

func run() error {
	var cfg bridge.Config
	flag.StringVar(&cfg.Name, "name", os.Getenv("MULTICA_NAME"), "display name stored in the pairing URI")
	flag.StringVar(&cfg.DirectURL, "direct-url", os.Getenv("MULTICA_DIRECT_URL"), "optional direct Multica URL for Smart Auto")
	flag.StringVar(&cfg.RelayURL, "relay-url", os.Getenv("MULTICA_RELAY_URL"), "public relay HTTP(S) or WS(S) base URL")
	flag.StringVar(&cfg.Target, "target", os.Getenv("MULTICA_TARGET_URL"), "local Multica HTTP(S) target URL")
	flag.StringVar(&cfg.BridgeSecret, "bridge-secret", os.Getenv("MULTICA_BRIDGE_SECRET"), "bridge bearer secret")
	flag.StringVar(&cfg.ClientToken, "client-token", os.Getenv("MULTICA_CLIENT_TOKEN"), "client token; generated when empty")
	flag.StringVar(&cfg.TunnelID, "tunnel-id", os.Getenv("MULTICA_TUNNEL_ID"), "optional tunnel ID for relay subdomain mode")
	flag.Parse()
	if err := cfg.Prepare(); err != nil {
		return err
	}

	uri, err := cfg.PairingURI()
	if err != nil {
		return err
	}
	fmt.Printf("Pairing URI:\n%s\n\nScan this QR code with Multica Android:\n", uri)
	if err := pairing.WriteQR(os.Stdout, uri); err != nil {
		return err
	}
	fmt.Println()

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	return bridge.Run(ctx, cfg)
}
