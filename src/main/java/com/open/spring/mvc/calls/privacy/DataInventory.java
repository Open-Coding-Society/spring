package com.open.spring.mvc.calls.privacy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The district data sheet, docs/data-inventory.yml: for each thing the calls product keeps, what it is,
 * where it lives, why, who can read it, how long it stays and how to delete it; plus what it never keeps,
 * where a shown screen goes and the outside services a call can reach. parse() refuses a sheet with a part
 * missing or misspelled and names it, so a broken file is never served half read. DataInventoryTest holds
 * the sheet against the code (docs/calls-privacy.md).
 */
public record DataInventory(int version, String updated, String screenRoute, List<String> neverKept,
        List<OutsideService> outsideServices, List<Entry> entries) {

    /** The sheet, from the folder Spring starts in: the repository, or /app in the Docker image. */
    public static final String FILE = "docs/data-inventory.yml";

    /**
     * table: rows in Spring's database; column: lines or fields inside something another feature keeps (a
     * chat's messages); memory: Spring's memory only, gone on a restart; file: files; browser: the
     * visitor's own browser.
     */
    public static final List<String> KINDS = List.of("table", "column", "memory", "file", "browser");

    // Where an entry's data is, as the code names it: a table, a section of a call room's state or of a TV's
    // feed, a key of the room's envelope, a service identity's kind, a relay channel, a Galène message kind,
    // the marker of a line in a chat, the class that holds it in memory, or a key in the browser's storage.
    private static final Pattern STORE = Pattern.compile("(table|room-state|tv-feed|envelope|service|relay|galene"
            + "|chat-line|memory|local-storage|session-storage) [A-Za-z0-9_:<>.-]+");

    private static final Set<String> SHEET_KEYS = Set.of("version", "updated", "screen_route", "never_kept",
            "outside_services", "entries");
    private static final Set<String> ENTRY_KEYS = Set.of("name", "kind", "where", "stores", "fields", "purpose",
            "who_can_read", "retention", "how_to_delete", "setting", "default");
    private static final Set<String> SERVICE_KEYS = Set.of("name", "what", "when", "sent", "setting", "default");

    /** One thing the product keeps. setting is the Spring setting that turns it on or sets how long it stays. */
    public record Entry(String name, String kind, String where, List<String> stores, List<String> fields, String purpose,
            String whoCanRead, String retention, String howToDelete, String setting,
            @JsonProperty("default") String byDefault) {
    }

    /** A service outside the school that a call can reach: what it is for, when it is reached and what it is sent. */
    public record OutsideService(String name, String what, String when, String sent, String setting,
            @JsonProperty("default") String byDefault) {
    }

    public static DataInventory read(Path file) throws IOException {
        return parse(Files.readString(file, StandardCharsets.UTF_8));
    }

    /** The sheet in a YAML string; IllegalArgumentException names the first part that is missing or wrong. */
    public static DataInventory parse(String yaml) {
        Map<?, ?> sheet = map(new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml), "the sheet", SHEET_KEYS);
        List<OutsideService> services = new ArrayList<>();
        for (Object item : list(sheet, "outside_services", "the sheet")) {
            Map<?, ?> service = map(item, "an outside service", SERVICE_KEYS);
            String label = "outside service " + text(service, "name", "an outside service");
            String[] setting = setting(service, label);
            services.add(new OutsideService(text(service, "name", label), text(service, "what", label),
                    text(service, "when", label), text(service, "sent", label), setting[0], setting[1]));
        }
        List<Entry> entries = new ArrayList<>();
        for (Object item : list(sheet, "entries", "the sheet")) {
            String label = "entry " + (entries.size() + 1);
            Map<?, ?> entry = map(item, label, ENTRY_KEYS);
            label += " (" + text(entry, "name", label) + ")";
            entries.add(entry(entry, label));
        }
        Object version = sheet.get("version");
        if (!(version instanceof Integer number) || number < 1) {
            throw refused("the sheet's version must be a whole number from 1");
        }
        return new DataInventory(number, text(sheet, "updated", "the sheet"), text(sheet, "screen_route", "the sheet"),
                texts(sheet, "never_kept", "the sheet"), List.copyOf(services), List.copyOf(entries));
    }

    /** Every sentence and name on the sheet, so a test can check each setting it mentions. */
    public List<String> allText() {
        List<String> text = new ArrayList<>(List.of(updated, screenRoute));
        text.addAll(neverKept);
        for (OutsideService service : outsideServices) {
            text.addAll(List.of(service.name(), service.what(), service.when(), service.sent()));
        }
        for (Entry entry : entries) {
            text.addAll(List.of(entry.name(), entry.where(), entry.purpose(), entry.whoCanRead(), entry.retention(),
                    entry.howToDelete()));
            text.addAll(entry.fields());
        }
        return text;
    }

    private static Entry entry(Map<?, ?> entry, String label) {
        String kind = text(entry, "kind", label);
        if (!KINDS.contains(kind)) {
            throw refused(label + " has kind " + kind + "; a kind is one of " + KINDS);
        }
        List<String> stores = texts(entry, "stores", label);
        for (String store : stores) {
            if (!STORE.matcher(store).matches()) {
                throw refused(label + " stores \"" + store + "\", which isn't a table, room-state, tv-feed, envelope, "
                        + "service, relay, galene, chat-line, memory, local-storage or session-storage name");
            }
        }
        String[] setting = setting(entry, label);
        return new Entry(text(entry, "name", label), kind, text(entry, "where", label), stores, texts(entry, "fields", label),
                text(entry, "purpose", label), text(entry, "who_can_read", label), text(entry, "retention", label),
                text(entry, "how_to_delete", label), setting[0], setting[1]);
    }

    // A setting and its default come together, or neither does.
    private static String[] setting(Map<?, ?> map, String label) {
        String setting = optionalText(map, "setting", label);
        String byDefault = optionalText(map, "default", label);
        if ((setting == null) != (byDefault == null)) {
            throw refused(label + (setting == null ? " has a default but no setting" : " names " + setting + " without its default"));
        }
        return new String[] { setting, byDefault };
    }

    private static Map<?, ?> map(Object value, String label, Set<String> keys) {
        if (!(value instanceof Map<?, ?> map)) {
            throw refused(label + " must be a set of keys");
        }
        for (Object key : map.keySet()) {
            if (!keys.contains(String.valueOf(key))) {
                throw refused(label + " has an unknown key " + key + "; it may have " + keys);
            }
        }
        return map;
    }

    private static List<?> list(Map<?, ?> map, String key, String label) {
        if (!(map.get(key) instanceof List<?> list) || list.isEmpty()) {
            throw refused(label + " has no " + key);
        }
        return list;
    }

    private static List<String> texts(Map<?, ?> map, String key, String label) {
        List<String> texts = new ArrayList<>();
        for (Object item : list(map, key, label)) {
            String text = scalar(item);
            if (text == null || text.isBlank()) {
                throw refused(label + " has an empty item in " + key);
            }
            texts.add(text.strip());
        }
        return List.copyOf(texts);
    }

    private static String text(Map<?, ?> map, String key, String label) {
        String text = optionalText(map, key, label);
        if (text == null) {
            throw refused(label + " has no " + key);
        }
        return text;
    }

    private static String optionalText(Map<?, ?> map, String key, String label) {
        if (!map.containsKey(key) || map.get(key) == null) {
            return null;
        }
        String text = scalar(map.get(key));
        if (text == null || text.isBlank()) {
            throw refused(label + "'s " + key + " must be words, not empty or a list");
        }
        return text.strip();
    }

    // YAML reads 30 as a number, false as a Boolean and 2026-12-17 as a date; the sheet means the words.
    private static String scalar(Object value) {
        if (value instanceof String || value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        if (value instanceof Date date) {
            return date.toInstant().atOffset(ZoneOffset.UTC).toLocalDate().toString();
        }
        return null;
    }

    private static IllegalArgumentException refused(String problem) {
        return new IllegalArgumentException(FILE + ": " + problem);
    }
}
