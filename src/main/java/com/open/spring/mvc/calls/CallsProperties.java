package com.open.spring.mvc.calls;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * The calls.* settings in application.properties; the safety rules' settings are in CallPolicySettings.
 * Every default is in a field initializer, so a key missing from application.properties changes
 * nothing, and CallsPropertiesBinderTest checks that every documented key binds to a field here (a
 * misspelt key would otherwise be ignored without a word).
 */
@Component
@ConfigurationProperties(prefix = "calls")
@Validated
@Data
public class CallsProperties {

    /** Off: every /api/calls route answers 404 calls_disabled and the calls tables aren't created. */
    private boolean enabled = true;

    /** The exact page origins that may call /api/calls (CallRequestGuard). */
    private List<String> allowedOrigins = new ArrayList<>(List.of(
            "https://pages.opencodingsociety.com", "https://open-coding-society.github.io",
            "http://localhost:4000", "http://localhost:4500", "http://localhost:4599", "http://localhost:4600",
            "http://127.0.0.1:4000", "http://127.0.0.1:4500", "http://127.0.0.1:4599", "http://127.0.0.1:4600"));

    /** What a call can be for, by the names Pages uses; the first is used when a request names none. */
    private List<String> purposes = new ArrayList<>(List.of("meeting", "standup", "board"));

    /**
     * How long a pass lasts. Galène can't take a pass back, so Spring sends out anyone who joins with
     * one it no longer stands behind; a short pass also lets Spring leave an empty room sooner.
     */
    private int tokenTtlSeconds = 60;

    /** Days attendance rows are kept before the nightly clean-up deletes them. */
    private int attendanceDays = 30;

    /**
     * What carries the video: "mesh" (the default) has the browsers send it straight to each other,
     * with Spring passing their connection messages (MeshRelay), so it needs no other server;
     * "galene" uses the Galène server below (GaleneModerators).
     */
    private String media = MESH;

    /** The browsers' own calls, when media is mesh. */
    private Mesh mesh = new Mesh();

    /** The Galène server that carries the video, when media is galene. */
    private Galene galene = new Galene();

    /** The room display: shared screens on a classroom TV, and TVs paired with a code. */
    @Valid
    private Display display = new Display();

    /** What a paired TV's feed answers (CallDisplayFeedService). */
    private Feed feed = new Feed();

    /** Paired TVs asking for their pass. */
    private Displays displays = new Displays();

    /** Per person, per channel limits of POST /api/calls/relay. */
    private Relay relay = new Relay();

    /** The school's time zone: the nightly clean-ups and "keep paired today" run on its clock. */
    private String schoolTimezone = "America/Los_Angeles";

    /**
     * The proxies whose X-Real-IP header Spring believes (TrustedClientAddress); a request from any
     * other address is counted by its own address. Loopback is the proxy in front of Spring.
     */
    private List<String> trustedProxies = new ArrayList<>(List.of("127.0.0.1", "::1"));

    public static final String MESH = "mesh";
    public static final String GALENE = "galene";

    /** Whether the browsers carry the video themselves (MeshRelay) rather than Galène. */
    public boolean isMesh() {
        return !GALENE.equalsIgnoreCase(media == null ? "" : media.trim());
    }

    /** Whether the video has somewhere to go: always for mesh, and once Galène's url and key are set. */
    public boolean isMediaConfigured() {
        return isMesh() || galene.isConfigured();
    }

    /** The key people's identities (CallIdentity) are made with: the mesh key, or Galène's. */
    public String identityKey() {
        return isMesh() ? mesh.key() : galene.getKey();
    }

    /** "mesh" or "galene": what carries the video, as pages are told. */
    public String mediaName() {
        return isMesh() ? MESH : GALENE;
    }

    /** The school's time zone; a value Java doesn't know falls back to UTC. */
    public ZoneId schoolZone() {
        try {
            return ZoneId.of(schoolTimezone == null ? "" : schoolTimezone.trim());
        } catch (RuntimeException e) {
            return ZoneId.of("UTC");
        }
    }

    @Data
    public static class Mesh {

        /**
         * The key identities are made with. Empty picks a random one each time Spring starts, which
         * is fine: a mesh call doesn't outlive Spring, since its connection messages go through it.
         */
        @lombok.ToString.Exclude
        private String key = "";

        /**
         * The STUN and TURN servers browsers use to find a way to each other, as RTCPeerConnection's
         * iceServers urls. Most networks need only STUN; a school network that blocks direct
         * connections needs a TURN server (turnUsername and turnCredential then apply to its urls).
         */
        private List<String> iceUrls = new ArrayList<>(List.of("stun:stun.l.google.com:19302", "stun:stun1.l.google.com:19302"));

        private String turnUsername = "";

        /** A secret: handed only to the people in a call, in their pass, and never in a settings answer. */
        @lombok.ToString.Exclude
        private String turnCredential = "";

        /** The most people in one call: every browser sends its video to every other one. */
        private int maxPeople = 8;

        /** How often a page says it is still in the call; one silent for three times this has left. */
        private int heartbeatSeconds = 10;

        @lombok.Getter(lombok.AccessLevel.NONE)
        @lombok.ToString.Exclude
        private final String randomKey = java.util.UUID.randomUUID() + "-" + java.util.UUID.randomUUID();

        String key() {
            return key == null || key.isBlank() ? randomKey : key;
        }

        /** RTCPeerConnection's iceServers: STUN urls plain, TURN urls with their username and credential. */
        public List<java.util.Map<String, Object>> iceServers() {
            List<java.util.Map<String, Object>> servers = new ArrayList<>();
            for (String url : iceUrls) {
                if (url == null || url.isBlank()) {
                    continue;
                }
                java.util.Map<String, Object> server = new java.util.LinkedHashMap<>();
                server.put("urls", url.trim());
                if (url.trim().startsWith("turn") && turnUsername != null && !turnUsername.isBlank()) {
                    server.put("username", turnUsername);
                    server.put("credential", turnCredential == null ? "" : turnCredential);
                }
                servers.add(server);
            }
            return servers;
        }
    }

    @Data
    public static class Galene {

        /** Where browsers reach Galène, like https://galene.opencodingsociety.com (served at the root of its host). */
        private String url = "";

        /** The group in groups/<group>.json, with "auto-subgroups": true; each call is the subgroup <group>/<room>. */
        private String group = "ocs";

        /**
         * The key Spring signs passes with: the base64url "k" of the HS256 key in that group's
         * authKeys, at least 32 bytes once decoded. The same value goes in both places. A secret.
         */
        @lombok.ToString.Exclude
        private String key = "";

        public boolean isConfigured() {
            return isSet(url) && isSet(group) && isSet(key);
        }

        /** Galène's WebSocket, which browsers and Spring connect to: ws(s)://<host>/ws. */
        public String endpoint() {
            String base = base();
            if (base.startsWith("https://")) {
                return "wss://" + base.substring("https://".length()) + "/ws";
            }
            if (base.startsWith("http://")) {
                return "ws://" + base.substring("http://".length()) + "/ws";
            }
            return base + "/ws";
        }

        /** The name Galène knows a call's room by: <group>/<room>. */
        public String groupOf(String room) {
            return group.trim() + "/" + room;
        }

        /** A pass's aud: the room's URL, which Galène matches by its path /group/<group>/<room>/. */
        public String audience(String room) {
            return base() + "/group/" + groupOf(room) + "/";
        }

        private String base() {
            String base = url.trim();
            return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        }

        private static boolean isSet(String value) {
            return value != null && !value.isBlank();
        }
    }

    /** calls.display.*: what goes on a room display, and classroom TVs paired with a code. */
    @Data
    public static class Display {

        /** What a student is asked before their screen goes on a room display. ASK_FIRST is the only choice. */
        private Consent consent = Consent.ASK_FIRST;

        /** Shared screens a room display shows at once. */
        @Min(1)
        private int maxShown = 4;

        /** Off: the pairing routes answer 404 pairing_disabled and no TV can be paired. */
        private boolean pairingEnabled = false;

        /** How long the code a TV shows can be used to pair it. */
        @Min(1)
        private int codeMinutes = 10;

        /** How long a paired TV keeps its room, at most: 12 hours, so a pairing never outlives the school day. */
        @Min(1)
        @Max(12)
        private int claimHours = 12;

        /** How long a teacher may keep a TV paired: TODAY ends the pairing at the night's clean-up, within claimHours. */
        private List<KeepPaired> keepPairedOptions = new ArrayList<>(List.of(KeepPaired.TODAY));

        /** Codes one address can open in codeMinutes, so one machine can't fill the table. */
        @Min(1)
        private int openCodesPerAddress = 20;

        /** Codes that may wait to be used at once, across every address. */
        @Min(1)
        private int openCodesMax = 500;

        public enum Consent {
            /** Nothing of a student's shows until they tap Allow, every time it is shown. */
            ASK_FIRST
        }

        public enum KeepPaired {
            /** Until the night's clean-up (03:30 school time), and never longer than claimHours. */
            TODAY
        }
    }

    /** calls.feed.*: how often a paired TV asks what to show. */
    @Data
    public static class Feed {

        /** Seconds between a TV's feed polls; the TV adds up to half a second of jitter. */
        private int minPollSeconds = 5;
    }

    /** calls.displays.*: a paired TV asking for its pass. */
    @Data
    public static class Displays {

        /** A TV asks for its pass at most once in this many seconds. */
        private int passPollSeconds = 2;
    }

    /** calls.relay.*: how often one person may post to a relay channel, per second. */
    @Data
    public static class Relay {

        private int pointerPerSecond = 4;

        private int codePerSecond = 1;

        private int handPerSecond = 2;
    }
}
