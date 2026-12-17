package com.open.spring.mvc.calls.privacy;

/** A small sheet in docs/data-inventory.yml's shape, for the tests that check how the file is read. */
final class SampleSheets {

    static final String ENTRY = """
              - name: Sample
                kind: table
                where: Spring's database
                stores: [table call_sample]
                fields: [who, when]
                purpose: To test the reader.
                who_can_read: Nobody.
                retention: A day.
                how_to_delete: Wait a day.
                setting: calls.attendance-days
                default: "30"
            """;

    private SampleSheets() {
    }

    static String withEntry(String entry) {
        return """
                version: 1
                updated: "2026-12-17"
                screen_route: A shown screen goes to the room's screen subgroup.
                never_kept:
                  - Recordings.
                outside_services:
                  - name: YouTube
                    what: The video on the TV.
                    when: After someone presses Play.
                    sent: The video's id.
                    setting: calls.video.enabled
                    default: "false"
                entries:
                """ + entry;
    }
}
