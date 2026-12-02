# Multica HTTPS/WSS tunnel

`relay` and `bridge` provide the relay fallback for Multica Android **Smart Auto**. The bridge makes one outbound WebSocket connection to the relay, so the computer running Multica does not need a public address or an inbound firewall exception. Yamux multiplexes HTTP requests, response streams, and bidirectional WebSocket traffic over that connection.

```mermaid title="Smart Auto tunnel"
flowchart LR
    App["Multica Android"] -->|"Direct HTTP(S) preferred"| Multica["Multica on your computer"]
    App -->|"Fallback HTTPS / WSS"| Relay["multica-relay"]
    Bridge["multica-bridge"] -->|"Outbound WSS + yamux"| Relay
    Bridge -->|"HTTP(S) to configured target"| Multica
```

## Security model

- Client and bridge credentials are separate bearer secrets. Comparisons use fixed-size hashes and constant-time comparison.
- The auth bootstrap exchanges the client token for a random, host-only session cookie with `HttpOnly; SameSite=Lax; Path=/`. HTTPS responses also set `Secure`.
- Every proxied request, including `/ws` and `/ws/*`, requires either that cookie or the client bearer token. Health checks are public and reveal only bridge presence.
- Use long, independently generated secrets and HTTPS in production. Do not put secrets in shell history, source control, or public pairing links.
- TLS terminates at the relay or its reverse proxy. This version is **not relay-zero-knowledge E2EE**: operate the relay on infrastructure you trust.
- Android pairing URIs contain the client token. Anyone who obtains one can use that tunnel until its token is changed.

Generate suitable secrets with a cryptographically secure generator, for example:

```sh
openssl rand -hex 32
```

Keep the relay's `MULTICA_CLIENT_TOKEN` and `MULTICA_BRIDGE_SECRET` stable across restarts. Store them in your deployment secret manager. A bridge generates a random client token only when `--client-token` is empty; for a usable deployment, explicitly pass the same client token configured on the relay.

## Build

Go 1.23 or newer is required.

```sh
cd tunnel
go build -o bin/multica-relay ./cmd/relay
go build -o bin/multica-bridge ./cmd/bridge
```

## Run a single root-path tunnel

Root-path mode is the default. It preserves application paths such as `/_next/static/*`, `/api/*`, and `/ws` without rewriting HTML.

On the relay host:

```sh
export MULTICA_CLIENT_TOKEN='<client-token>'
export MULTICA_BRIDGE_SECRET='<bridge-secret>'
./bin/multica-relay --listen :8080
```

On the computer running Multica:

```sh
export MULTICA_BRIDGE_SECRET='<bridge-secret>'
export MULTICA_CLIENT_TOKEN='<client-token>'
./bin/multica-bridge \
  --name 'My Multica' \
  --relay-url 'https://relay.example.com' \
  --target 'http://<your-host>:3000'
```

Add `--direct-url 'https://direct.example.com'` when Smart Auto should try a direct route first. The direct URL is used only in the pairing data; the bridge always sends traffic to `--target`.

At startup the bridge prints both the pairing URI and a terminal QR code:

```text
multica://connect?name=<urlencoded>&direct=<urlencoded-optional>&relay=<urlencoded>&token=<token>
```

Scan the QR code with Multica Android. Do not share screenshots of it publicly.

### Configuration

Every bridge flag also has an environment variable:

| Flag | Environment variable | Required | Meaning |
|---|---|---:|---|
| `--name` | `MULTICA_NAME` | No | Display name in the pairing URI |
| `--direct-url` | `MULTICA_DIRECT_URL` | No | Direct HTTP(S) URL for Smart Auto |
| `--relay-url` | `MULTICA_RELAY_URL` | Yes | Relay base URL (`http`, `https`, `ws`, or `wss`) |
| `--target` | `MULTICA_TARGET_URL` | Yes | Local Multica HTTP(S) URL; no path prefix |
| `--bridge-secret` | `MULTICA_BRIDGE_SECRET` | Yes | Secret shared only with the relay |
| `--client-token` | `MULTICA_CLIENT_TOKEN` | No | Client token; randomly generated if omitted |
| `--tunnel-id` | `MULTICA_TUNNEL_ID` | No | Explicit ID when connecting to a multi-tunnel relay |

Relay flags and environment variables:

| Flag | Environment variable | Default | Meaning |
|---|---|---|---|
| `--listen` | `MULTICA_RELAY_LISTEN` | `:8080` | HTTP listen address |
| `--client-token` | `MULTICA_CLIENT_TOKEN` | None | Client bearer token |
| `--bridge-secret` | `MULTICA_BRIDGE_SECRET` | None | Bridge bearer secret |
| `--tunnel-domain` | `MULTICA_TUNNEL_DOMAIN` | Empty | Enables subdomain routing when set |
| `--allowed-origins` | `MULTICA_ALLOWED_ORIGINS` | Empty | Comma-separated additional exact origins |

The relay listens for plain HTTP and is intended to sit behind a TLS reverse proxy. Forward `Host`, `X-Forwarded-Proto`, `X-Forwarded-For`, and WebSocket upgrade headers.

## HTTP API

### Bootstrap a WebView session

```sh
curl -c cookies.txt \
  -H "Authorization: Bearer ${MULTICA_CLIENT_TOKEN}" \
  'https://relay.example.com/_multica_relay/auth'
```

A JSON POST is also accepted:

```sh
curl -c cookies.txt \
  -H 'Content-Type: application/json' \
  -d "{\"token\":\"${MULTICA_CLIENT_TOKEN}\"}" \
  'https://relay.example.com/_multica_relay/auth'
```

Add `?redirect=1` to a successful GET bootstrap to receive a `302` redirect to `/`. Auth responses use `Cache-Control: no-store`. Sessions expire server-side after 24 hours; restarting the relay also invalidates them.

After bootstrapping, pass the cookie on every request:

```sh
curl -b cookies.txt 'https://relay.example.com/_multica_relay/health'
curl -b cookies.txt 'https://relay.example.com/'
```

The health endpoint does not require a cookie and returns:

```json
{"status":"ok","bridge_connected":true}
```

## Optional multi-tunnel subdomain mode

Set `--tunnel-domain relay.example.com` on the relay and configure a wildcard DNS record and certificate for `*.relay.example.com`. Each tunnel ID is one lowercase DNS label.

Start a bridge with its tunnel-specific relay URL:

```sh
./bin/multica-bridge \
  --name 'Desk' \
  --relay-url 'https://desk.relay.example.com' \
  --target 'http://<your-host>:3000' \
  --bridge-secret "${MULTICA_BRIDGE_SECRET}" \
  --client-token "${MULTICA_CLIENT_TOKEN}"
```

The relay selects the tunnel from the host (`desk` in this example), and the pairing QR code contains that same subdomain URL. Alternatively, `--tunnel-id desk` explicitly adds the ID to the bridge connect request; when using that form, still provide the tunnel-specific subdomain URL for pairing.

The current lightweight configuration shares its client token and bridge secret across tunnels. Each tunnel has one active bridge; a replacement connection disconnects the previous one.

## Docker Compose

The example file builds the relay using only `tunnel/` as its context:

```sh
export MULTICA_CLIENT_TOKEN='<client-token>'
export MULTICA_BRIDGE_SECRET='<bridge-secret>'
docker compose -f tunnel/docker-compose.example.yml up --build
```

For subdomain mode, also set `MULTICA_TUNNEL_DOMAIN=relay.example.com`. `MULTICA_ALLOWED_ORIGINS` is optional. Put the published container port behind one of the TLS reverse proxies below.

### Caddy

Caddy forwards WebSocket upgrades automatically:

```caddyfile
relay.example.com {
    reverse_proxy relay:8080
}
```

For multi-tunnel mode, use a wildcard site such as `*.relay.example.com` and configure an appropriate wildcard certificate.

### Nginx

Define the upgrade mapping in the `http` block, then configure the server:

```nginx
map $http_upgrade $connection_upgrade {
    default upgrade;
    ''      close;
}

server {
    listen 443 ssl;
    server_name relay.example.com;

    # Configure your TLS certificate here.

    location / {
        proxy_pass http://relay:8080;
        proxy_http_version 1.1;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection $connection_upgrade;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_read_timeout 1h;
    }
}
```

For multi-tunnel mode, set `server_name *.relay.example.com;` and use a wildcard certificate.

## Test

```sh
cd tunnel
go vet ./...
go test -race ./...
```

The integration suite starts dynamic in-process upstream, relay, and bridge instances. It covers GET, POST, request/response cookies, a 2 MiB streamed response, bidirectional text and binary WebSocket messages, HTTP and WebSocket auth rejection, and forced-disconnect reconnect recovery.

## CI template

The GitHub Actions workflow is shipped as `tunnel/ci/tunnel-ci.yml`. Install it as `.github/workflows/tunnel-ci.yml` to run `go vet ./...`, `go test -race ./...`, and the Linux, macOS, and Windows cross-build matrix on pull requests.
