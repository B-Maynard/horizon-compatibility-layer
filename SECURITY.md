# Security and private reports

Use **Security → Report a vulnerability** on the project's GitHub repository
if available. Otherwise ask a maintainer for a private channel without
posting details. Include the revision, platform, launch mode, affected
component and a minimal reproduction using disposable data. Do not attach
a server directory, world, backup, control token or unredacted log.

## Operating the server

- Treat mods, scripts, native libraries and server ZIPs as executable code.
  The managed server is not sandboxed. Run it as a dedicated unprivileged
  account, using a private install directory and build cache. Windows
  control files inherit the directory's permissions.
- Keep `.horizon/` private. Its `engine.json` contains a token for server
  commands. Never forward the loopback control port. Keep online mode and
  whitelist enforcement on. Check [network settings](docs/managed-server.md#run-and-invite-players)
  before allowing remote players.
- Stop the server before copying it. Store backups outside checkouts and
  protect them like the original server: they can contain credentials,
  player information and other backups. Test restores in isolation.
- Use disposable worlds for experimental terrain and JNI work. Offline
  test configurations are not for public servers.
