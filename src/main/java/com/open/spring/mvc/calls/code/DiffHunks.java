package com.open.spring.mvc.calls.code;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A pull request file's patch (GitHub's unified diff) read into hunks of lines, each with its old and new line
 * numbers, as the pages' walkthrough-diff.js reads it. Only the TV's window is built from it here.
 */
final class DiffHunks {

    /** One line of a hunk: added, removed or context, its numbers (null on the side it isn't on), and its text. */
    record Line(String kind, Integer oldNumber, Integer newNumber, String text) {
    }

    record Hunk(String header, List<Line> lines) {
    }

    private static final Pattern HEADER = Pattern.compile("@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@.*");

    private DiffHunks() {
    }

    static List<Hunk> parse(String patch) {
        List<Hunk> hunks = new ArrayList<>();
        if (patch == null || patch.isEmpty()) {
            return hunks;
        }
        String[] rows = patch.split("\n", -1);
        int count = rows.length > 0 && rows[rows.length - 1].isEmpty() ? rows.length - 1 : rows.length;
        Hunk current = null;
        int oldNumber = 0;
        int newNumber = 0;
        for (int i = 0; i < count; i++) {
            String row = rows[i];
            Matcher header = HEADER.matcher(row);
            if (header.matches()) {
                oldNumber = Integer.parseInt(header.group(1));
                newNumber = Integer.parseInt(header.group(2));
                current = new Hunk(row, new ArrayList<>());
                hunks.add(current);
                continue;
            }
            if (current == null || row.startsWith("\\")) {
                continue; // before the first hunk, or "\ No newline at end of file"
            }
            char sign = row.isEmpty() ? ' ' : row.charAt(0);
            String text = row.isEmpty() ? "" : row.substring(1);
            if (sign == '+') {
                current.lines().add(new Line("added", null, newNumber++, text));
            } else if (sign == '-') {
                current.lines().add(new Line("removed", oldNumber++, null, text));
            } else {
                current.lines().add(new Line("context", oldNumber++, newNumber++, text));
            }
        }
        return hunks;
    }

    /** The index of a line named R<n> (new side) or L<n> (old side) in a hunk, or -1. */
    static int indexOf(Hunk hunk, String line) {
        if (line == null || line.length() < 2) {
            return -1;
        }
        boolean right = line.charAt(0) == 'R';
        int number;
        try {
            number = Integer.parseInt(line.substring(1));
        } catch (NumberFormatException e) {
            return -1;
        }
        for (int i = 0; i < hunk.lines().size(); i++) {
            Integer at = right ? hunk.lines().get(i).newNumber() : hunk.lines().get(i).oldNumber();
            if (at != null && at == number) {
                return i;
            }
        }
        return -1;
    }
}
