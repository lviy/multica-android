// Package tunnelwire adapts a WebSocket to the yamux stream multiplexer.
package tunnelwire

import (
	"context"
	"io"
	"time"

	"github.com/coder/websocket"
	"github.com/hashicorp/yamux"
)

const maxMessageSize = 1 << 20

func config() *yamux.Config {
	cfg := yamux.DefaultConfig()
	cfg.EnableKeepAlive = true
	cfg.KeepAliveInterval = 20 * time.Second
	cfg.ConnectionWriteTimeout = 15 * time.Second
	cfg.LogOutput = io.Discard
	return cfg
}

// NewServer creates the relay side of a multiplexed tunnel.
func NewServer(ctx context.Context, conn *websocket.Conn) (*yamux.Session, error) {
	conn.SetReadLimit(maxMessageSize)
	return yamux.Server(websocket.NetConn(ctx, conn, websocket.MessageBinary), config())
}

// NewClient creates the bridge side of a multiplexed tunnel.
func NewClient(ctx context.Context, conn *websocket.Conn) (*yamux.Session, error) {
	conn.SetReadLimit(maxMessageSize)
	return yamux.Client(websocket.NetConn(ctx, conn, websocket.MessageBinary), config())
}
