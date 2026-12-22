# Music Bot

Discord music bot using Java 17+ and Lavalink. On Linux or macOS, `bot.sh` prepares the runtime files and starts Lavalink and the bot.

## First run

1. Install Java 17 or later, Docker Engine, and Docker Compose support from the Docker CLI.
2. Make sure `java` and `docker` are available to your user.
3. Copy `.env.example` to `.env` and set `DISCORD_TOKEN`.
4. Run:

```sh
chmod +x bot.sh
./bot.sh start
```

The script downloads Lavalink when its JAR is missing, starts yt-cipher in a local Docker container, copies the example Lavalink configuration when needed, and builds the bot with the Gradle Wrapper. The Wrapper downloads its Gradle distribution and dependencies. Lavalink downloads its configured YouTube plugin when it starts. Each fresh start or restart creates a new private Lavalink password and passes it to both processes. yt-cipher is bound to localhost on port 8001 and is stopped with the bot.

The first run needs an internet connection. Review `lavalink/application.yml` if you need to customize Lavalink settings; it is intentionally excluded from Git.

## Manage

```sh
./bot.sh status
./bot.sh logs
./bot.sh restart
./bot.sh stop
```

`bot.sh` is for Linux/macOS. On Windows, run `gradlew.bat shadowJar`, then start Lavalink and the bot with Java. Keep `.env`, downloaded JAR files, logs, build output, and local Lavalink settings out of Git.

## Commands

Use these in a text channel the bot can read. Join a voice channel before playing music.

| Command | Function |
| --- | --- |
| `!입장` | Join your voice channel |
| `!재생 <search or URL>` | Play or enqueue music |
| `!스킵` | Skip the current track |
| `!일시정지` / `!재개` | Pause or resume |
| `!현재곡` | Show the current track |
| `!대기열` | Show the queue |
| `!볼륨 <0-100>` | Set volume |
| `!반복 <모드>` | Set repeat mode |
| `!퇴장` | Leave the voice channel |
