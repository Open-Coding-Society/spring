package com.open.spring.mvc.calls.privacy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * The district data sheet (docs/data-inventory.yml) against the code. Each table the calls and capstone
 * features create, each JPA entity there (help_request_teams included) and each room-state and TV-feed
 * section has an entry; no entry names a table or section that isn't there; every entry says how long
 * it is kept and how to delete it; and every setting the sheet names exists, with the default it says.
 * A lane that adds storage and forgets the sheet fails here. Nothing starts Spring.
 */
class DataInventoryTest {

    private static final Pattern SETTING_IN_TEXT = Pattern.compile(
            "\\b((?:calls|mentor-hours|capstone|matching|calendar|courses)(?:\\.[a-z0-9-]+)+)");

    // Sections the GitHub round's lanes add, listed on the sheet before they are built: code-together's walk, site
    // and pair, github-showcase's ship. Each is excused from "on the sheet but not in the code" only while the code
    // doesn't have it; once built it is checked like every other section, and the name can leave this list.
    static final Set<String> PLANNED_SECTIONS = Set.of("room-state walk", "room-state site", "room-state pair",
            "room-state ship", "tv-feed site", "tv-feed ship");

    private static DataInventory sheet;
    private static CallsCodeCatalog code;

    // Read once, on first use, so the tests of how a file is read run even while the sheet is broken.
    private static DataInventory sheet() throws IOException {
        if (sheet == null) {
            sheet = DataInventory.read(Path.of(DataInventory.FILE));
        }
        return sheet;
    }

    private static CallsCodeCatalog code() throws IOException {
        if (code == null) {
            code = new CallsCodeCatalog();
        }
        return code;
    }

    private static Set<String> stored(String type) throws IOException {
        return sheet().entries().stream().flatMap(entry -> entry.stores().stream())
                .filter(store -> store.startsWith(type + " "))
                .map(store -> store.substring(type.length() + 1))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> missing(Set<String> needed, Set<String> listed) {
        Set<String> missing = new TreeSet<>(needed);
        missing.removeAll(listed);
        return missing;
    }

    // What the sheet lists of one kind of section that the code doesn't have, less the planned ones not built yet.
    private static Set<String> listedButAbsent(String type, Set<String> sections) throws IOException {
        Set<String> absent = missing(stored(type), sections);
        absent.removeIf(name -> PLANNED_SECTIONS.contains(type + " " + name));
        return absent;
    }

    @Test
    void theScanReadsTheApplicationsClasses() throws Exception {
        assertTrue(code.classCount() > 500, "only " + code().classCount() + " classes were read");
        assertTrue(code.tablesCreated().size() >= 15, code().tablesCreated().toString());
        assertTrue(code.roomStateSections().size() >= 10, code().roomStateSections().toString());
        assertTrue(code.feedSections().size() >= 10, code().feedSections().toString());
    }

    @Test
    void everyTableTheFeaturesCreateHasAnEntry() throws Exception {
        Set<String> tables = code().tablesCreated();

        assertTrue(tables.contains("help_request_teams"), tables.toString());
        assertEquals(Set.of(), missing(tables, stored("table")), "tables the sheet doesn't list");
    }

    @Test
    void everyEntitysTableHasAnEntry() throws Exception {
        Set<String> entities = code().entityTables();

        assertTrue(entities.contains("call_attendance"), entities.toString());
        assertEquals(Set.of(), missing(entities, stored("table")), "entity tables the sheet doesn't list");
    }

    @Test
    void everyTableTheSheetListsIsOneTheCodeCreates() throws Exception {
        Set<String> created = new TreeSet<>(code.tablesCreated());
        created.addAll(code.entityTables());

        assertEquals(Set.of(), missing(stored("table"), created), "tables on the sheet that nothing creates");
    }

    @Test
    void everyRoomStateSectionHasAnEntryAndNoOtherIsListed() throws Exception {
        Set<String> sections = code().roomStateSections();

        assertEquals(Set.of(), missing(sections, stored("room-state")), "room-state sections the sheet doesn't list");
        assertEquals(Set.of(), listedButAbsent("room-state", sections), "room-state sections on the sheet that don't exist");
    }

    @Test
    void everyTvFeedSectionHasAnEntryAndNoOtherIsListed() throws Exception {
        Set<String> sections = code().feedSections();

        assertEquals(Set.of(), missing(sections, stored("tv-feed")), "TV feed sections the sheet doesn't list");
        assertEquals(Set.of(), listedButAbsent("tv-feed", sections), "TV feed sections on the sheet that don't exist");
    }

    @Test
    void everyClassTheSheetSaysHoldsSomethingInMemoryExists() throws Exception {
        CallsCodeCatalog catalog = code();
        Set<String> missing = stored("memory").stream().filter(name -> !catalog.hasClassNamed(name))
                .collect(Collectors.toCollection(TreeSet::new));

        assertFalse(stored("memory").isEmpty());
        assertEquals(Set.of(), missing, "classes on the sheet that don't exist");
    }

    @Test
    void everyEntrySaysWhatItIsWhereItIsHowLongWhoReadsItAndHowToDeleteIt() throws Exception {
        assertTrue(sheet.entries().size() >= 25, sheet().entries().size() + " entries");
        for (DataInventory.Entry entry : sheet().entries()) {
            for (String part : new String[] { entry.where(), entry.purpose(), entry.whoCanRead(), entry.retention(),
                    entry.howToDelete() }) {
                assertFalse(part == null || part.isBlank(), entry.name());
            }
            assertFalse(entry.fields().isEmpty(), entry.name() + " lists no fields");
        }
    }

    @Test
    void theSettingsAreReadAsSpringBootBindsThem() throws Exception {
        Map<String, String> settings = code().settings();

        // CallsProperties has both getMesh() and isMesh(); the binder reads calls.mesh.* through getMesh().
        assertEquals("8", settings.get("calls.mesh.max-people"));
        assertTrue(settings.get("calls.mesh.ice-urls").startsWith("stun:"), settings.get("calls.mesh.ice-urls"));
        assertFalse(settings.containsKey("calls.mesh"));
        assertEquals("false", settings.get("calls.display.pairing-enabled"));
    }

    @Test
    void everySettingTheSheetNamesExistsWithTheDefaultItStates() throws Exception {
        Map<String, String> settings = code().settings();
        List<String> wrong = new ArrayList<>();
        Stream.concat(
                sheet().entries().stream().map(entry -> new String[] { entry.name(), entry.setting(), entry.byDefault() }),
                sheet().outsideServices().stream().map(service -> new String[] { service.name(), service.setting(), service.byDefault() }))
                .filter(named -> named[1] != null)
                .forEach(named -> {
                    if (!settings.containsKey(named[1])) {
                        wrong.add(named[0] + ": no setting " + named[1]);
                    } else if (!settings.get(named[1]).equals(named[2])) {
                        wrong.add(named[0] + ": " + named[1] + " is " + settings.get(named[1]) + " out of the box, not " + named[2]);
                    }
                });

        assertEquals(List.of(), wrong);
    }

    @Test
    void everySettingTheTextMentionsExists() throws Exception {
        Set<String> settings = code().settings().keySet();
        Set<String> unknown = new TreeSet<>();
        for (String text : sheet().allText()) {
            Matcher setting = SETTING_IN_TEXT.matcher(text);
            while (setting.find()) {
                if (!settings.contains(setting.group(1))) {
                    unknown.add(setting.group(1));
                }
            }
        }

        assertEquals(Set.of(), unknown, "settings the sheet's words name that don't exist");
    }

    @Test
    void mentorLeadsAreOnTheSheetOnlyOnceTheyAreBuilt() throws Exception {
        boolean built = code().hasPackageNamed("mentorleads");
        boolean listed = sheet().entries().stream().anyMatch(entry -> entry.name().toLowerCase().contains("mentor lead"));

        assertEquals(built, listed, built ? "mentor leads keep data the sheet doesn't list" : "the sheet lists mentor leads, which aren't built");
    }

    @Test
    void theSheetSaysWhatIsNeverKeptWhereAShownScreenGoesAndWhichOutsideServicesAreUsed() throws Exception {
        assertTrue(sheet.neverKept().size() >= 3, sheet().neverKept().toString());
        assertTrue(sheet.screenRoute().contains("screen"), sheet().screenRoute());
        assertTrue(sheet.outsideServices().stream().anyMatch(service -> service.name().equals("YouTube")),
                "the video on the TV plays from YouTube");
    }

    @Test
    void gitHubIsAskedBySpringAloneAndWhatItSaysStaysInMemory() throws Exception {
        DataInventory.OutsideService gitHub = sheet().outsideServices().stream()
                .filter(service -> service.name().equals("GitHub")).findFirst().orElseThrow();
        assertEquals("calls.github.enabled", gitHub.setting(), "one switch turns every GitHub feature off");
        assertTrue(gitHub.sent().contains("api.github.com"), gitHub.sent());

        DataInventory.Entry answers = sheet().entries().stream()
                .filter(entry -> entry.stores().contains("memory GitHubCache")).findFirst().orElseThrow();
        assertEquals("memory", answers.kind(), "GitHub's answers are never written to the database");
        assertEquals("calls.github.cache-minutes", answers.setting());
    }

    @Test
    void aPlannedSectionIsOneTheSheetListsForTheLiveCall() throws Exception {
        Set<String> listed = new TreeSet<>(stored("room-state").stream().map(name -> "room-state " + name).toList());
        listed.addAll(stored("tv-feed").stream().map(name -> "tv-feed " + name).toList());

        assertEquals(Set.of(), missing(PLANNED_SECTIONS, listed), "planned sections the sheet doesn't list");
        DataInventory.Entry live = sheet().entries().stream()
                .filter(entry -> entry.stores().contains("room-state walk")).findFirst().orElseThrow();
        assertEquals("memory", live.kind(), "what a call shows from GitHub lives only while the call runs");
    }

    @Test
    void anEntryWithNoRetentionIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> DataInventory.parse(SampleSheets.withEntry(SampleSheets.ENTRY.replace("    retention: A day.\n", ""))));

        assertTrue(refused.getMessage().contains("retention"), refused.getMessage());
    }

    @Test
    void anEntryWithNoWayToDeleteItIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> DataInventory.parse(SampleSheets.withEntry(SampleSheets.ENTRY.replace("    how_to_delete: Wait a day.\n", ""))));

        assertTrue(refused.getMessage().contains("how_to_delete"), refused.getMessage());
    }

    @Test
    void anEntryOfAKindTheSheetDoesntHaveIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> DataInventory.parse(SampleSheets.withEntry(SampleSheets.ENTRY.replace("kind: table", "kind: cloud"))));

        assertTrue(refused.getMessage().contains("cloud"), refused.getMessage());
    }

    @Test
    void aSettingWithoutItsDefaultIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> DataInventory.parse(SampleSheets.withEntry(SampleSheets.ENTRY.replace("    default: \"30\"\n", ""))));

        assertTrue(refused.getMessage().contains("default"), refused.getMessage());
    }

    @Test
    void aStoreThatIsntOneOfTheKnownPlacesIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> DataInventory.parse(SampleSheets.withEntry(SampleSheets.ENTRY.replace("table call_sample", "cupboard call_sample"))));

        assertTrue(refused.getMessage().contains("cupboard"), refused.getMessage());
    }

    @Test
    void aSampleSheetReadsBackAsWritten() {
        DataInventory read = DataInventory.parse(SampleSheets.withEntry(SampleSheets.ENTRY));

        DataInventory.Entry entry = read.entries().get(0);
        assertEquals("Sample", entry.name());
        assertEquals("table", entry.kind());
        assertEquals(List.of("table call_sample"), entry.stores());
        assertEquals(List.of("who", "when"), entry.fields());
        assertEquals("calls.attendance-days", entry.setting());
        assertEquals("30", entry.byDefault());
        assertEquals("Spring's database", entry.where());
    }
}
