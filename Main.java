package com.musicbot;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.arbjerg.lavalink.client.Helpers;
import dev.arbjerg.lavalink.client.LavalinkClient;
import dev.arbjerg.lavalink.client.Link;
import dev.arbjerg.lavalink.client.NodeOptions;
import dev.arbjerg.lavalink.client.player.LavalinkLoadResult;
import dev.arbjerg.lavalink.client.player.PlaylistLoaded;
import dev.arbjerg.lavalink.client.player.SearchResult;
import dev.arbjerg.lavalink.client.player.Track;
import dev.arbjerg.lavalink.client.player.TrackLoaded;
import dev.arbjerg.lavalink.client.event.EmittedEvent;
import dev.arbjerg.lavalink.client.event.PlayerUpdateEvent;
import dev.arbjerg.lavalink.client.event.ReadyEvent;
import dev.arbjerg.lavalink.client.event.StatsEvent;
import dev.arbjerg.lavalink.client.event.TrackEndEvent;
import dev.arbjerg.lavalink.client.event.TrackExceptionEvent;
import dev.arbjerg.lavalink.client.event.TrackStartEvent;
import dev.arbjerg.lavalink.client.event.TrackStuckEvent;
import dev.arbjerg.lavalink.client.event.WebSocketClosedEvent;
import dev.arbjerg.lavalink.client.loadbalancing.RegionGroup;
import dev.arbjerg.lavalink.client.loadbalancing.builtin.VoiceRegionPenaltyProvider;
import dev.arbjerg.lavalink.libraries.jda.JDAVoiceUpdateListener;
import dev.arbjerg.lavalink.protocol.v4.Message;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.GuildVoiceState;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.concrete.VoiceChannel;
import net.dv8tion.jda.api.entities.channel.middleman.AudioChannel;
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel;
import net.dv8tion.jda.api.events.guild.voice.GuildVoiceUpdateEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.utils.cache.CacheFlag;

import java.awt.Color;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Main extends ListenerAdapter {

    private static final String PREFIX = "!";
    // 한글 명령어 + 영어 별칭. 영문 키보드로 친 한글(wotod -> 재생)은 아래 변환기로 이 집합과 대조한다.
    private static final Set<String> KNOWN_COMMANDS = Set.of(
            "입장", "join", "dlqwkd",
            "퇴장", "나가", "leave", "stop", "disconnect", "dc","xhlwkd",
            "재생", "p", "play", "wotod",
            "스킵", "s", "skip", "next", "tmzlq",
            "일시정지", "pause", "dlftlwjdwl",
            "재개", "다시재생", "resume","woro",
            "볼륨", "vol", "volume", "qhffba",
            "현재곡", "np", "nowplaying", "now","gusworhr",
            "대기열", "큐", "q", "queue","eorlduf",
            "반복", "loop", "repeat", "qksqhr");
    private static final Set<String> REPEAT_ARGS = Set.of("한곡", "track", "전체", "queue", "해제", "off");
    private static final String INITIAL_CHARS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    private static final String MEDIAL_CHARS = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ";
    // 초성 인덱스 -> 종성 인덱스 (없으면 -1)
    private static final int[] FINAL_BY_INITIAL = {1, 2, 4, 7, -1, 8, 16, 17, -1, 19, 20, 21, 22, -1, 23, 24, 25, 26, 27};

    private record JamoToken(boolean vowel, int index) {}
    private static final int DEFAULT_VOLUME = 30;
    private static final int MAX_HISTORY_SIZE = 30;
    private static final Gson GSON = new Gson();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private static final Map<String, String> ENV = loadEnv();
    private static final String TOKEN_ENV_KEY = getEnv("DISCORD_TOKEN_KEY", "DISCORD_TOKEN");
    private static final String DISCORD_TOKEN = getEnv(TOKEN_ENV_KEY, "");

    private static volatile JDA jdaRef;
    private static volatile LavalinkClient lavalinkRef;

    private static final long BOT_STARTED_AT_MS = System.currentTimeMillis();
    private static final Path UPTIME_FILE = Path.of("uptime_history.json");
    private static final ScheduledExecutorService UPTIME_SCHEDULER = Executors.newSingleThreadScheduledExecutor();
    private static final Map<Long, Integer> hourlyUpMinutes = new ConcurrentHashMap<>();
    private static final List<Long> bootHistory = Collections.synchronizedList(new ArrayList<>());
    private static volatile long firstRecordedHour = System.currentTimeMillis() / 3600_000L;

    record TrackInfo(String title, String author, long durationMs, String uri, String requestedBy, String artworkUrl) {}
    record HistoryItem(TrackInfo track, long playedAtMs) {}
    record PlayerSnapshot(long positionMs, long updatedAtMs, boolean connected) {}

    enum RepeatMode { OFF, TRACK, QUEUE }


    private static final Map<Long, Deque<Track>> queues = new ConcurrentHashMap<>();
    private static final Map<Long, Deque<HistoryItem>> playHistory = new ConcurrentHashMap<>();
    private static final Map<Long, TrackInfo> nowPlaying = new ConcurrentHashMap<>();
    private static final Map<Long, Track> nowPlayingRaw = new ConcurrentHashMap<>();
    private static final Map<Long, Boolean> voiceConnected = new ConcurrentHashMap<>();
    private static final Map<Long, Integer> volumes = new ConcurrentHashMap<>();
    private static final Map<Long, Boolean> paused = new ConcurrentHashMap<>();
    private static final Map<Long, PlayerSnapshot> playerSnapshots = new ConcurrentHashMap<>();
    private static final Map<Long, RepeatMode> repeatModes = new ConcurrentHashMap<>();
    private static final Map<Long, Set<Long>> skipVotes = new ConcurrentHashMap<>();
    private static final Map<Long, Long> lastTextChannelId = new ConcurrentHashMap<>();
    private static final Map<String, String> requesterNames = new ConcurrentHashMap<>();



    public static void main(String[] args) throws Exception {
        String token = DISCORD_TOKEN;
        if (token.isBlank()) {
            System.err.println("[오류] " + TOKEN_ENV_KEY + " 환경변수가 설정되지 않았습니다.");
            return;
        }

        String lavalinkPassword = System.getenv("LAVALINK_PASSWORD");
        if (lavalinkPassword == null || lavalinkPassword.isBlank()) {
            System.err.println("[오류] Lavalink 비밀번호가 전달되지 않았습니다. bot.sh로 실행하세요.");
            return;
        }

        long botUserId = Helpers.getUserIdFromToken(token);
        LavalinkClient lavalink = new LavalinkClient(botUserId);
        lavalink.getLoadBalancer().addPenaltyProvider(new VoiceRegionPenaltyProvider());
        registerLavalinkListeners(lavalink);

        NodeOptions nodeOptions = new NodeOptions.Builder()
                .setName("local-node")
                .setServerUri(URI.create("ws://127.0.0.1:2333/v4/websocket"))
                .setPassword(lavalinkPassword)
                .setRegionFilter(RegionGroup.US)
                .build();
        lavalink.addNode(nodeOptions);
        lavalinkRef = lavalink;

        JDABuilder builder = JDABuilder.createDefault(
                        token,
                        GatewayIntent.GUILD_MESSAGES,
                        GatewayIntent.MESSAGE_CONTENT,
                        GatewayIntent.GUILD_VOICE_STATES
                )
                .disableCache(CacheFlag.EMOJI, CacheFlag.STICKER, CacheFlag.SCHEDULED_EVENTS)
                .setVoiceDispatchInterceptor(new JDAVoiceUpdateListener(lavalink))
                .addEventListeners(new Main());

        jdaRef = builder.build();
        try {
            jdaRef.awaitReady();
            System.out.println("[JDA] 봇 준비 완료! 접속된 서버 수: " + jdaRef.getGuilds().size());
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Convert a typed string (e.g. wotod, qhffba) to a known command.
     * Handles Korean two-bulshik input by mapping initial+medial to full Hangul.
     * Also lowercases and trims for case-insensitive matching.
     */
    private static String normalizeCommand(String input) {
        if (input == null || input.isBlank()) return input;
        String s = input.toLowerCase(Locale.ROOT).trim();
        // 직접 매핑된 별칭이 있으면 바로 반환
        if (KNOWN_COMMANDS.contains(s)) return s;
        // 초성+중성 조합으로 한글 단어 변환 시도 (wotod -> 재생, qhffba -> 볼륨 등)
        String hangul = jamoToHangul(s);
        if (hangul != null) return hangul;
        return s; // 매칭 안 되면 원문 반환 (default case에 걸림)
    }

    /**
     * Convert a string of jamo (initial+medial) to full Hangul if possible.
     * e.g. "wotod" -> "재생", "qhffba" -> "볼륨"
     */
    private static String jamoToHangul(String input) {
        // 초성 매핑 (a=ㄱ, b=ㄲ, c=ㄴ, d=ㄷ, e=ㄸ, f=ㄹ, g=ㅁ, h=ㅂ, i=ㅃ, j=ㅅ, k=ㅆ, l=ㅇ, m=ㅈ, n=ㅉ, o=ㅊ, p=ㅋ, q=ㅌ, r=ㅍ, s=ㅎ)
        // 중성 매핑 (a=ㅏ, e=ㅐ, i=ㅑ, o=ㅒ, u=ㅓ, w=ㅔ, y=ㅕ, t=ㅖ, ...)
        // 종성 매핑은 선택 사항이며, 여기서는 초성+중성만으로 완성품 생성
        if (input.length() < 2) return null;

        char first = input.charAt(0);
        char second = input.charAt(1);

        // 초성 인덱스 찾기
        int initIdx = -1;
        for (int i = 0; i < INITIAL_CHARS.length(); i++) {
            if (INITIAL_CHARS.charAt(i) == first) {
                initIdx = i;
                break;
            }
        }
        if (initIdx < 0) return null; // 초성이 아니면 변환 불가

        // 중성 인덱스 찾기
        int medIdx = -1;
        for (int i = 0; i < MEDIAL_CHARS.length(); i++) {
            if (MEDIAL_CHARS.charAt(i) == second) {
                medIdx = i;
                break;
            }
        }
        if (medIdx < 0) return null; // 중성이 아니면 변환 불가

        // 초성 인덱스를 기반으로 종성 인덱스 결정 (있다면)
        int finalIdx = FINAL_BY_INITIAL[initIdx];

        // 완성된 글자 색인 계산 (초성 * 21(중성 개수) + 중성 인덱스 + (종성 인덱스가 있으면 추가))
        // 여기서는 초성*21 + 중성 로만 계산 (종성 없음 가정)
        char base = (char) (0xAC00 + initIdx * 21 + medIdx);
        String result = String.valueOf(base);

        // 만약 종성이 있으면 추가 (선택 사항)
        if (finalIdx >= 0 && finalIdx < 28) {
            result = result + (char) (0x11A7 + finalIdx); // 종성 문자 범위
        }

        return result;
    }

    private static void recordHistory(long guildId, TrackInfo info) {
        if (info == null) return;
        Deque<HistoryItem> hist = playHistory.computeIfAbsent(guildId, k -> new ConcurrentLinkedDeque<>());
        hist.addFirst(new HistoryItem(info, System.currentTimeMillis()));
        while (hist.size() > MAX_HISTORY_SIZE) {
            hist.removeLast();
        }
    }

    private static void startUptimeTracker() {
        loadUptimeHistory();
        long nowMs = System.currentTimeMillis();
        long currentHour = nowMs / 3600_000L;
        if (firstRecordedHour <= 0 || currentHour < firstRecordedHour) {
            firstRecordedHour = currentHour;
        }
        bootHistory.add(nowMs);
        while (bootHistory.size() > 20) {
            bootHistory.remove(0);
        }
        hourlyUpMinutes.merge(currentHour, 1, (oldVal, one) -> Math.min(60, oldVal + 1));
        saveUptimeHistory();

        UPTIME_SCHEDULER.scheduleAtFixedRate(() -> {
            try {
                boolean isUp = (jdaRef != null && jdaRef.getStatus() == JDA.Status.CONNECTED);
                if (isUp) {
                    long hr = System.currentTimeMillis() / 3600_000L;
                    hourlyUpMinutes.merge(hr, 1, (oldVal, one) -> Math.min(60, oldVal + 1));
                }
                long cutoffHour = (System.currentTimeMillis() / 3600_000L) - 168;
                hourlyUpMinutes.keySet().removeIf(h -> h < cutoffHour);
                saveUptimeHistory();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }, 1, 1, TimeUnit.MINUTES);
    }

    private static synchronized void loadUptimeHistory() {
        if (!Files.exists(UPTIME_FILE)) return;
        try {
            String raw = Files.readString(UPTIME_FILE, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(raw).getAsJsonObject();
            if (obj.has("firstHour")) {
                firstRecordedHour = obj.get("firstHour").getAsLong();
            }
            if (obj.has("hours") && obj.get("hours").isJsonObject()) {
                JsonObject hrs = obj.getAsJsonObject("hours");
                for (Map.Entry<String, JsonElement> entry : hrs.entrySet()) {
                    try {
                        long hr = Long.parseLong(entry.getKey());
                        int mins = entry.getValue().getAsInt();
                        hourlyUpMinutes.put(hr, mins);
                    } catch (NumberFormatException ignored) {}
                }
            }
            if (obj.has("boots") && obj.get("boots").isJsonArray()) {
                for (JsonElement el : obj.getAsJsonArray("boots")) {
                    bootHistory.add(el.getAsLong());
                }
            }
        } catch (Exception e) {
            System.err.println("[Uptime] 기록 파일 로드 실패: " + e.getMessage());
        }
    }

    private static synchronized void saveUptimeHistory() {
        try {
            JsonObject out = new JsonObject();
            out.addProperty("firstHour", firstRecordedHour);
            JsonObject hrs = new JsonObject();
            for (Map.Entry<Long, Integer> e : hourlyUpMinutes.entrySet()) {
                hrs.addProperty(String.valueOf(e.getKey()), e.getValue());
            }
            out.add("hours", hrs);
            JsonArray bootsArr = new JsonArray();
            synchronized (bootHistory) {
                for (Long b : bootHistory) {
                    bootsArr.add(b);
                }
            }
            out.add("boots", bootsArr);
            Files.writeString(UPTIME_FILE, GSON.toJson(out), StandardCharsets.UTF_8);
        } catch (Exception e) {
            System.err.println("[Uptime] 기록 파일 저장 실패: " + e.getMessage());
        }
    }

    private static String buildUptimeJson() {
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        boolean online = (jdaRef != null && jdaRef.getStatus() == JDA.Status.CONNECTED);
        long ping = (jdaRef != null) ? jdaRef.getGatewayPing() : -1L;
        long nowMs = System.currentTimeMillis();
        long currentHour = nowMs / 3600_000L;

        out.addProperty("online", online);
        out.addProperty("pingMs", ping);
        out.addProperty("startedAtMs", BOT_STARTED_AT_MS);
        out.addProperty("uptimeMs", nowMs - BOT_STARTED_AT_MS);

        JsonArray hoursArr = new JsonArray();
        int recordedHoursCount = 0;
        int upHoursCount = 0;

        for (int i = 71; i >= 0; i--) {
            long h = currentHour - i;
            JsonObject hObj = new JsonObject();
            hObj.addProperty("hourEpoch", h);
            hObj.addProperty("timestampMs", h * 3600_000L);
            int upMins = hourlyUpMinutes.getOrDefault(h, 0);
            hObj.addProperty("upMinutes", upMins);

            String status;
            if (h < firstRecordedHour && upMins == 0) {
                status = "NODATA";
            } else {
                recordedHoursCount++;
                if (upMins >= 45 || (h == currentHour && online)) {
                    status = "UP";
                    upHoursCount++;
                } else if (upMins > 0) {
                    status = "PARTIAL";
                    upHoursCount++;
                } else {
                    status = "DOWN";
                }
            }
            hObj.addProperty("status", status);
            hoursArr.add(hObj);
        }

        double pct = recordedHoursCount > 0 ? (upHoursCount * 100.0 / recordedHoursCount) : 100.0;
        out.addProperty("uptimePercent", pct);
        out.add("hours", hoursArr);

        JsonArray bootsArr = new JsonArray();
        synchronized (bootHistory) {
            for (Long b : bootHistory) {
                bootsArr.add(b);
            }
        }
        out.add("boots", bootsArr);
        return out.toString();
    }

    private static void registerLavalinkListeners(LavalinkClient lavalink) {
        lavalink.on(ReadyEvent.class).subscribe(event ->
                System.out.println("[Lavalink] 노드 준비 완료! 세션 ID: " + event.getSessionId()));

        lavalink.on(StatsEvent.class).subscribe(event -> {});

        lavalink.on(EmittedEvent.class).subscribe(event -> {
            if (event instanceof TrackStartEvent startEvent) {
                long guildId = startEvent.getGuildId();
                Track track = startEvent.getTrack();
                TrackInfo info = toTrackInfo(guildId, track);
                nowPlaying.put(guildId, info);
                nowPlayingRaw.put(guildId, track);
                paused.put(guildId, false);
                skipVotes.remove(guildId);
                playerSnapshots.put(guildId, new PlayerSnapshot(0L, System.currentTimeMillis(), true));
                recordHistory(guildId, info);
                System.out.println("[TrackStart] guild=" + guildId + " title=" + track.getInfo().getTitle());
            } else if (event instanceof TrackEndEvent endEvent) {
                long guildId = endEvent.getGuildId();
                Message.EmittedEvent.TrackEndEvent.AudioTrackEndReason reason = endEvent.getEndReason();
                System.out.println("[TrackEnd] guild=" + guildId + " reason=" + reason);
                if (reason.getMayStartNext()) {
                    advanceQueue(guildId, endEvent.getTrack(), false);
                }
            } else if (event instanceof TrackExceptionEvent excEvent) {
                long guildId = excEvent.getGuildId();
                System.err.println("[TrackException] guild=" + guildId + " err=" + excEvent.getException().getMessage());
                advanceQueue(guildId, excEvent.getTrack(), true);
            } else if (event instanceof TrackStuckEvent stuckEvent) {
                long guildId = stuckEvent.getGuildId();
                System.err.println("[TrackStuck] guild=" + guildId + " thresholdMs=" + stuckEvent.getThresholdMs());
                advanceQueue(guildId, stuckEvent.getTrack(), true);
            } else if (event instanceof WebSocketClosedEvent wsEvent) {
                System.out.println("[WebSocketClosed] guild=" + wsEvent.getGuildId() + " code=" + wsEvent.getCode() + " reason=" + wsEvent.getReason());
            }
        });

        lavalink.on(PlayerUpdateEvent.class).subscribe(event -> {
            long guildId = event.getGuildId();
            var state = event.getState();
            playerSnapshots.put(guildId, new PlayerSnapshot(
                    Math.max(0L, state.getPosition()),
                    System.currentTimeMillis(),
                    Boolean.TRUE.equals(voiceConnected.get(guildId))
            ));
        });
    }

    private static void advanceQueue(long guildId, Track endedTrack, boolean forceSkip) {
        if (lavalinkRef == null) return;
        Deque<Track> q = queues.computeIfAbsent(guildId, k -> new ConcurrentLinkedDeque<>());
        RepeatMode mode = repeatModes.getOrDefault(guildId, RepeatMode.OFF);

        Track next = null;
        if (!forceSkip && mode == RepeatMode.TRACK && endedTrack != null) {
            next = endedTrack.makeClone();
        } else {
            if (mode == RepeatMode.QUEUE && endedTrack != null) {
                q.offerLast(endedTrack.makeClone());
            }
            next = q.pollFirst();
        }

        Link link = lavalinkRef.getOrCreateLink(guildId);
        if (next != null) {
            Track toPlay = next;
            int vol = volumes.getOrDefault(guildId, DEFAULT_VOLUME);
            TrackInfo nextInfo = toTrackInfo(guildId, toPlay);
            nowPlaying.put(guildId, nextInfo);
            nowPlayingRaw.put(guildId, toPlay);
            paused.put(guildId, false);
            playerSnapshots.put(guildId, new PlayerSnapshot(0L, System.currentTimeMillis(), true));

            link.createOrUpdatePlayer()
                    .setTrack(toPlay)
                    .setVolume(vol)
                    .setPaused(false)
                    .subscribe();
        } else {
            nowPlaying.remove(guildId);
            nowPlayingRaw.remove(guildId);
            paused.put(guildId, false);
            skipVotes.remove(guildId);
            playerSnapshots.put(guildId, new PlayerSnapshot(0L, System.currentTimeMillis(), Boolean.TRUE.equals(voiceConnected.get(guildId))));

            link.createOrUpdatePlayer()
                    .setTrack(null)
                    .setPaused(false)
                    .subscribe();
        }
    }

    @Override
    public void onReady(net.dv8tion.jda.api.events.session.ReadyEvent event) {
        System.out.println("[JDA] 로그인 성공: " + event.getJDA().getSelfUser().getAsTag());
    }

    @Override
    public void onGuildVoiceUpdate(GuildVoiceUpdateEvent event) {
        if (jdaRef == null) return;
        long selfId = jdaRef.getSelfUser().getIdLong();
        Guild guild = event.getGuild();
        long guildId = guild.getIdLong();

        if (event.getMember().getIdLong() == selfId) {
            boolean connected = event.getChannelJoined() != null;
            voiceConnected.put(guildId, connected);
            if (!connected) {
                nowPlaying.remove(guildId);
                nowPlayingRaw.remove(guildId);
                paused.put(guildId, false);
                skipVotes.remove(guildId);
            }
        }
    }

    @Override
    public void onMessageReceived(MessageReceivedEvent event) {
        if (event.getAuthor().isBot() || !event.isFromGuild()) return;
        String raw = event.getMessage().getContentRaw().trim();
        if (!raw.startsWith(PREFIX)) return;

        Guild guild = event.getGuild();
        long guildId = guild.getIdLong();
        MessageChannel channel = event.getChannel();
        lastTextChannelId.put(guildId, channel.getIdLong());

        String withoutPrefix = raw.substring(PREFIX.length()).trim();
        if (withoutPrefix.isEmpty()) return;
        String[] parts = withoutPrefix.split("\\s+", 2);
        // 대소문자 구분이 필요한 자판 변환(shift=쌍자음)을 위해 소문자화 전에 정규화한다.
        String cmd = normalizeCommand(parts[0]);
        String arg = parts.length > 1 ? parts[1].trim() : "";

        switch (cmd) {
            case "입장", "join", "dlqwkd" -> handleJoinCommand(event, null);
            case "퇴장", "나가", "leave", "stop", "disconnect", "dc", "xhlwkd" -> handleLeaveCommand(event);
            case "재생", "p", "play", "wotod" -> {
                if (arg.isEmpty()) {
                    sendEmbed(channel, "사용법: `!재생 <노래 제목 또는 URL>`");
                    return;
                }
                handlePlayCommand(event, arg);
            }
            case "스킵", "s", "skip", "next", "tmzlq" -> handleSkipCommand(event);
            case "일시정지", "pause", "dlftlwjdwl" -> handlePauseCommand(event, true);
            case "재개", "다시재생", "resume", "woro" -> handlePauseCommand(event, false);
            case "볼륨", "vol", "volume", "qhffba" -> handleVolumeCommand(event, arg);
            case "현재곡", "np", "nowplaying", "now", "gusworhr" -> sendNowPlayingEmbed(channel, guildId);
            case "대기열", "큐", "q", "queue", "eorlduf" -> sendQueueEmbed(channel, guildId);
            case "반복", "loop", "repeat", "qksqhr" -> handleRepeatCommand(event, arg);
            default -> {}
        }
    }

    @Override
    public void onButtonInteraction(ButtonInteractionEvent event) {
        if (!event.isFromGuild() || event.getGuild() == null) return;
        long guildId = event.getGuild().getIdLong();
        String id = event.getComponentId();
        switch (id) {
            case "music:pause_resume" -> {
                boolean curPaused = paused.getOrDefault(guildId, false);
                setPausedState(guildId, !curPaused);
                event.replyEmbeds(messageEmbed(!curPaused ? "일시정지했습니다." : "재생을 재개했습니다.")).setEphemeral(true).queue();
            }
            case "music:skip" -> {
                advanceQueue(guildId, nowPlayingRaw.get(guildId), true);
                event.replyEmbeds(messageEmbed("다음 곡으로 넘어갑니다.")).setEphemeral(true).queue();
            }
            case "music:queue" -> {
                event.deferReply(true).queue();
                Deque<Track> q = queues.getOrDefault(guildId, new ConcurrentLinkedDeque<>());
                if (q.isEmpty()) {
                    event.getHook().sendMessageEmbeds(messageEmbed("대기열이 비어 있습니다.")).queue();
                } else {
                    StringBuilder sb = new StringBuilder();
                    int idx = 1;
                    for (Track t : q) {
                        if (idx > 10) {
                            sb.append("...외 ").append(q.size() - 10).append("곡");
                            break;
                        }
                        sb.append(idx++).append(". ").append(t.getInfo().getTitle()).append("\n");
                    }
                    event.getHook().sendMessageEmbeds(messageEmbed(sb.toString())).queue();
                }
            }
        }
    }

    private void handleJoinCommand(MessageReceivedEvent event, AudioChannel targetChannel) {
        Guild guild = event.getGuild();
        Member member = event.getMember();
        if (member == null) return;

        AudioChannel channelToJoin = targetChannel;
        if (channelToJoin == null) {
            GuildVoiceState vs = member.getVoiceState();
            if (vs == null || !vs.inAudioChannel() || vs.getChannel() == null) {
                sendEmbed(event.getChannel(), "먼저 음성 채널에 입장해 주세요.");
                return;
            }
            channelToJoin = vs.getChannel();
        }

        guild.getAudioManager().openAudioConnection(channelToJoin);
        voiceConnected.put(guild.getIdLong(), true);
        volumes.putIfAbsent(guild.getIdLong(), DEFAULT_VOLUME);
        sendEmbed(event.getChannel(), "**" + channelToJoin.getName() + "** 채널에 입장했습니다.");
    }

    private void handleLeaveCommand(MessageReceivedEvent event) {
        Guild guild = event.getGuild();
        long guildId = guild.getIdLong();
        queues.remove(guildId);
        nowPlaying.remove(guildId);
        nowPlayingRaw.remove(guildId);
        paused.put(guildId, false);
        voiceConnected.put(guildId, false);
        if (lavalinkRef != null) {
            lavalinkRef.getOrCreateLink(guildId).destroy().subscribe();
        }
        guild.getAudioManager().closeAudioConnection();
        sendEmbed(event.getChannel(), "음성 채널에서 퇴장하고 대기열을 초기화했습니다.");
    }

    private void handlePlayCommand(MessageReceivedEvent event, String query) {
        Guild guild = event.getGuild();
        Member member = event.getMember();
        if (member == null || lavalinkRef == null) return;

        GuildVoiceState vs = member.getVoiceState();
        if (!Boolean.TRUE.equals(voiceConnected.get(guild.getIdLong()))) {
            if (vs != null && vs.inAudioChannel() && vs.getChannel() != null) {
                guild.getAudioManager().openAudioConnection(vs.getChannel());
                voiceConnected.put(guild.getIdLong(), true);
                volumes.putIfAbsent(guild.getIdLong(), DEFAULT_VOLUME);
            } else {
                sendEmbed(event.getChannel(), "먼저 음성 채널에 입장해 주세요.");
                return;
            }
        }

        String identifier = (query.startsWith("http://") || query.startsWith("https://"))
                ? query
                : "ytsearch:" + query;

        long guildId = guild.getIdLong();
        String requester = member.getEffectiveName();
        Link link = lavalinkRef.getOrCreateLink(guildId);

        link.loadItem(identifier).subscribe(result -> {
            if (result instanceof TrackLoaded trackLoaded) {
                Track track = trackLoaded.getTrack();
                enqueueOrPlay(guildId, track, requester, event.getChannel());
            } else if (result instanceof SearchResult searchResult) {
                List<Track> tracks = searchResult.getTracks();
                if (tracks.isEmpty()) {
                    sendEmbed(event.getChannel(), "검색 결과가 없습니다.");
                    return;
                }
                Track first = tracks.get(0);
                enqueueOrPlay(guildId, first, requester, event.getChannel());
            } else if (result instanceof PlaylistLoaded playlistLoaded) {
                List<Track> tracks = playlistLoaded.getTracks();
                if (tracks.isEmpty()) {
                    sendEmbed(event.getChannel(), "재생목록이 비어 있습니다.");
                    return;
                }
                for (Track t : tracks) {
                    rememberRequester(guildId, t, requester);
                }
                Deque<Track> q = queues.computeIfAbsent(guildId, k -> new ConcurrentLinkedDeque<>());
                for (Track t : tracks) {
                    q.offerLast(t);
                }
                sendEmbed(event.getChannel(), "재생목록에서 **" + tracks.size() + "곡**을 대기열에 추가했습니다.");
                if (!nowPlaying.containsKey(guildId)) {
                    advanceQueue(guildId, null, true);
                }
            } else {
                System.err.println("[TrackLoad] guild=" + guildId + " query=" + query
                        + " result=" + result.getClass().getSimpleName() + " detail=" + result);
                sendEmbed(event.getChannel(), "트랙을 불러오지 못했습니다. Lavalink 로그를 확인해 주세요.");
            }
        }, error -> {
            System.err.println("[TrackLoad] guild=" + guildId + " query=" + query
                    + " error=" + error.getMessage());
            error.printStackTrace();
            sendEmbed(event.getChannel(), "트랙 요청 중 Lavalink 오류가 발생했습니다.");
        });
    }

    private static void enqueueOrPlay(long guildId, Track track, String requester, MessageChannel notifyChannel) {
        rememberRequester(guildId, track, requester);
        Deque<Track> q = queues.computeIfAbsent(guildId, k -> new ConcurrentLinkedDeque<>());

        if (!nowPlaying.containsKey(guildId)) {
            TrackInfo info = toTrackInfo(guildId, track);
            nowPlaying.put(guildId, info);
            nowPlayingRaw.put(guildId, track);
            paused.put(guildId, false);
            int vol = volumes.getOrDefault(guildId, DEFAULT_VOLUME);
            lavalinkRef.getOrCreateLink(guildId)
                    .createOrUpdatePlayer()
                    .setTrack(track)
                    .setVolume(vol)
                    .setPaused(false)
                    .subscribe();
            if (notifyChannel != null) {
                sendEmbed(notifyChannel, "재생을 시작합니다: **" + track.getInfo().getTitle() + "** (신청자: " + requester + ")");
            }
        } else {
            q.offerLast(track);
            if (notifyChannel != null) {
                sendEmbed(notifyChannel, "대기열에 추가했습니다: **" + track.getInfo().getTitle() + "** (대기열 " + q.size() + "번째)");
            }
        }
    }

    private void handleSkipCommand(MessageReceivedEvent event) {
        long guildId = event.getGuild().getIdLong();
        if (!nowPlaying.containsKey(guildId)) {
            sendEmbed(event.getChannel(), "현재 재생 중인 곡이 없습니다.");
            return;
        }
        advanceQueue(guildId, nowPlayingRaw.get(guildId), true);
        sendEmbed(event.getChannel(), "현재 곡을 건너뛰었습니다.");
    }

    private void handlePauseCommand(MessageReceivedEvent event, boolean pauseTarget) {
        long guildId = event.getGuild().getIdLong();
        setPausedState(guildId, pauseTarget);
        sendEmbed(event.getChannel(), pauseTarget ? "일시정지했습니다." : "재생을 재개했습니다.");
    }

    private static void setPausedState(long guildId, boolean pauseTarget) {
        paused.put(guildId, pauseTarget);
        if (lavalinkRef != null) {
            lavalinkRef.getOrCreateLink(guildId)
                    .createOrUpdatePlayer()
                    .setPaused(pauseTarget)
                    .subscribe();
        }
    }

    private void handleVolumeCommand(MessageReceivedEvent event, String arg) {
        long guildId = event.getGuild().getIdLong();
        if (arg.isEmpty()) {
            int cur = volumes.getOrDefault(guildId, DEFAULT_VOLUME);
            sendEmbed(event.getChannel(), "현재 볼륨은 **" + cur + "%**입니다.");
            return;
        }
        try {
            int vol = Integer.parseInt(arg);
            vol = Math.max(0, Math.min(100, vol));
            volumes.put(guildId, vol);
            if (lavalinkRef != null) {
                lavalinkRef.getOrCreateLink(guildId)
                        .createOrUpdatePlayer()
                        .setVolume(vol)
                        .subscribe();
            }
            sendEmbed(event.getChannel(), "볼륨을 **" + vol + "%**로 설정했습니다.");
        } catch (NumberFormatException e) {
            sendEmbed(event.getChannel(), "0부터 100 사이의 숫자를 입력해 주세요.");
        }
    }

    private void handleRepeatCommand(MessageReceivedEvent event, String arg) {
        long guildId = event.getGuild().getIdLong();
        RepeatMode nextMode;
        if ("한곡".equals(arg) || "track".equalsIgnoreCase(arg)) {
            nextMode = RepeatMode.TRACK;
        } else if ("전체".equals(arg) || "queue".equalsIgnoreCase(arg)) {
            nextMode = RepeatMode.QUEUE;
        } else if ("해제".equals(arg) || "off".equalsIgnoreCase(arg)) {
            nextMode = RepeatMode.OFF;
        } else {
            RepeatMode cur = repeatModes.getOrDefault(guildId, RepeatMode.OFF);
            nextMode = switch (cur) {
                case OFF -> RepeatMode.TRACK;
                case TRACK -> RepeatMode.QUEUE;
                case QUEUE -> RepeatMode.OFF;
            };
        }
        repeatModes.put(guildId, nextMode);
        String label = switch (nextMode) {
            case OFF -> "반복 해제";
            case TRACK -> "한 곡 반복";
            case QUEUE -> "대기열 전체 반복";
        };
        sendEmbed(event.getChannel(), "반복 모드: **" + label + "**");
    }

    private void sendNowPlayingEmbed(MessageChannel channel, long guildId) {
        TrackInfo np = nowPlaying.get(guildId);
        if (np == null) {
            sendEmbed(channel, "현재 재생 중인 곡이 없습니다.");
            return;
        }
        EmbedBuilder eb = new EmbedBuilder()
                .setColor(Color.WHITE)
                .setTitle(" 현재 재생 중")
                .setDescription("**[" + np.title() + "](" + np.uri() + ")**\n아티스트: " + np.author() + "\n신청자: " + np.requestedBy());
        if (np.artworkUrl() != null && !np.artworkUrl().isBlank()) {
            eb.setThumbnail(np.artworkUrl());
        }
        channel.sendMessageEmbeds(eb.build())
                .setComponents(ActionRow.of(
                        Button.secondary("music:pause_resume", "\uC77C\uC2DC\uC815\uC9C0/\uC7AC\uAC1C"),
                        Button.secondary("music:skip", "\uAC74\uB108\uB6F0\uAE30"),
                        Button.secondary("music:queue", "\uB300\uAE30\uC5F4")
                )).queue();
    }

    private void sendQueueEmbed(MessageChannel channel, long guildId) {
        Deque<Track> q = queues.getOrDefault(guildId, new ConcurrentLinkedDeque<>());
        TrackInfo np = nowPlaying.get(guildId);
        EmbedBuilder eb = new EmbedBuilder()
                .setColor(Color.WHITE)
                .setTitle(" 재생 대기열 (" + q.size() + "곡)");
        StringBuilder sb = new StringBuilder();
        if (np != null) {
            sb.append("**현재 재생:** ").append(np.title()).append(" (신청: ").append(np.requestedBy()).append(")\n\n");
        }
        if (q.isEmpty()) {
            sb.append("대기열에 예약된 곡이 없습니다.");
        } else {
            int i = 1;
            for (Track t : q) {
                if (i > 10) {
                    sb.append("\n...외 ").append(q.size() - 10).append("곡");
                    break;
                }
                TrackInfo ti = toTrackInfo(guildId, t);
                sb.append("`").append(i++).append(".` **").append(ti.title()).append("** - ").append(ti.author())
                        .append(" (신청: ").append(ti.requestedBy()).append(")\n");
            }
        }
        eb.setDescription(sb.toString());
        channel.sendMessageEmbeds(eb.build()).queue();
    }

    private static net.dv8tion.jda.api.entities.MessageEmbed messageEmbed(String description) {
        return new EmbedBuilder().setColor(Color.WHITE).setDescription(description).build();
    }

    private static void sendEmbed(MessageChannel channel, String description) {
        channel.sendMessageEmbeds(messageEmbed(description)).queue();
    }

    private static void rememberRequester(long guildId, Track track, String requester) {
        if (track == null || requester == null) return;
        String key = guildId + ":" + track.getInfo().getIdentifier();
        requesterNames.put(key, requester);
    }

    private static TrackInfo toTrackInfo(long guildId, Track track) {
        var info = track.getInfo();
        String key = guildId + ":" + info.getIdentifier();
        String req = requesterNames.getOrDefault(key, "대시보드");
        String art = info.getArtworkUrl();
        if ((art == null || art.isBlank()) && info.getUri() != null) {
            String ytId = extractYoutubeId(info.getUri());
            if (ytId != null) {
                art = "https://img.youtube.com/vi/" + ytId + "/hqdefault.jpg";
            }
        }
        return new TrackInfo(
                info.getTitle(),
                info.getAuthor(),
                info.getLength(),
                info.getUri() != null ? info.getUri() : "",
                req,
                art != null ? art : ""
        );
    }

    private static String extractYoutubeId(String uri) {
        Pattern p = Pattern.compile("(?:v=|youtu\\.be/|shorts/)([A-Za-z0-9_-]{11})");
        Matcher m = p.matcher(uri);
        return m.find() ? m.group(1) : null;
    }

    private static Member findMember(Guild guild, String userId) {
        if (guild == null || userId == null || userId.isBlank()) return null;
        Member cached = guild.getMemberById(userId);
        if (cached != null) return cached;
        try {
            return guild.retrieveMemberById(userId).complete();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Map<String, String> loadEnv() {
        Map<String, String> map = new HashMap<>(System.getenv());
        String envPath = System.getenv("MUSICBOT_ENV_FILE");
        Path p = (envPath != null && !envPath.isBlank()) ? Path.of(envPath) : Path.of(".env");
        if (Files.exists(p)) {
            try {
                for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                    int idx = trimmed.indexOf('=');
                    if (idx > 0) {
                        String k = trimmed.substring(0, idx).trim();
                        String v = trimmed.substring(idx + 1).trim();
                        if ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'"))) {
                            v = v.substring(1, v.length() - 1);
                        }
                        map.put(k, v);
                    }
                }
            } catch (IOException ignored) {}
        }
        return map;
    }

    private static String getEnv(String key, String def) {
        String v = ENV.get(key);
        return (v != null && !v.isBlank()) ? v.trim() : def;
    }
}
