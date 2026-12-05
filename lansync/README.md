# SimpMusic LAN synchronization

The lansync module is SimpMusic's single Android/Desktop LAN synchronization engine. It synchronizes
favorite songs, liked albums, saved playlist references, and locally created playlists through the existing authenticated Ktor HTTPS/WSS
session, durable outbox, host change log, Lamport versions, and Room adapters.

Protocol v3 adds liked-album references alongside playlist metadata and entry-level ordered records.
Both devices must use v3; existing pairing credentials and sync state are retained. See
[implementation-status.md](docs/implementation-status.md) for verified scope and limitations.
