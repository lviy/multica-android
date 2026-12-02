FROM golang:1.23-alpine AS build
WORKDIR /src

COPY go.mod go.sum ./
RUN go mod download

COPY . .
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/multica-relay ./cmd/relay

FROM alpine:3.22
RUN apk add --no-cache ca-certificates \
    && addgroup -S relay \
    && adduser -S -G relay relay
COPY --from=build /out/multica-relay /usr/local/bin/multica-relay

ENV MULTICA_RELAY_LISTEN=":8080"
EXPOSE 8080
USER relay
ENTRYPOINT ["/usr/local/bin/multica-relay"]
