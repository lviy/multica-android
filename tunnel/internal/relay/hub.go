package relay

import (
	"context"
	"errors"
	"fmt"
	"net"
	"sync"

	"github.com/hashicorp/yamux"
)

var errBridgeUnavailable = errors.New("bridge is not connected")

type tunnelHub struct {
	mu       sync.RWMutex
	sessions map[string]*yamux.Session
}

func newTunnelHub() *tunnelHub {
	return &tunnelHub{sessions: make(map[string]*yamux.Session)}
}

func (h *tunnelHub) put(id string, session *yamux.Session) {
	h.mu.Lock()
	old := h.sessions[id]
	h.sessions[id] = session
	h.mu.Unlock()
	if old != nil && old != session {
		_ = old.Close()
	}
}

func (h *tunnelHub) remove(id string, session *yamux.Session) {
	h.mu.Lock()
	if h.sessions[id] == session {
		delete(h.sessions, id)
	}
	h.mu.Unlock()
}

func (h *tunnelHub) get(id string) *yamux.Session {
	h.mu.RLock()
	session := h.sessions[id]
	h.mu.RUnlock()
	if session == nil || session.IsClosed() {
		return nil
	}
	return session
}

func (h *tunnelHub) connected(id string) bool {
	return h.get(id) != nil
}

func (h *tunnelHub) open(ctx context.Context, id string) (net.Conn, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	session := h.get(id)
	if session == nil {
		return nil, errBridgeUnavailable
	}
	stream, err := session.OpenStream()
	if err != nil {
		h.remove(id, session)
		_ = session.Close()
		return nil, fmt.Errorf("%w: %v", errBridgeUnavailable, err)
	}
	if err := ctx.Err(); err != nil {
		_ = stream.Close()
		return nil, err
	}
	return stream, nil
}

func (h *tunnelHub) close(id string) {
	h.mu.Lock()
	session := h.sessions[id]
	delete(h.sessions, id)
	h.mu.Unlock()
	if session != nil {
		_ = session.Close()
	}
}

func (h *tunnelHub) closeAll() {
	h.mu.Lock()
	sessions := make([]*yamux.Session, 0, len(h.sessions))
	for id, session := range h.sessions {
		sessions = append(sessions, session)
		delete(h.sessions, id)
	}
	h.mu.Unlock()
	for _, session := range sessions {
		_ = session.Close()
	}
}
