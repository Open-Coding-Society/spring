package com.open.spring.mvc.github;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Refs and file paths as they may go into a GitHub request's address: a ref is a branch, tag or sha with no
 * ".." and no empty part, and a file path is encoded one name at a time, so no part of either can climb out of
 * its place or add a query. Also percent-decoding and encoding exactly as the pages' encodeURIComponent and
 * decodeURIComponent do, which GitHubLinkRules uses so both sides read a link the same way.
 */
public final class GitHubPaths {

    private static final Pattern REF = Pattern.compile("[A-Za-z0-9._/-]{1,200}");
    private static final Pattern FULL_SHA = Pattern.compile("[0-9a-f]{40}");
    private static final int MAX_PATH = 1024;
    private static final int MAX_NAME = 255;
    // encodeURIComponent leaves these as they are and encodes every other character's UTF-8 bytes.
    private static final String UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()";

    private GitHubPaths() {
    }

    /** A branch, tag or sha as it may go into an address, or LINK_NOT_ALLOWED. */
    public static String ref(String ref) {
        if (ref == null || !REF.matcher(ref).matches() || ref.contains("..") || ref.contains("//")
                || ref.startsWith("/") || ref.endsWith("/")) {
            throw new GitHubException(GitHubException.Code.LINK_NOT_ALLOWED);
        }
        return ref;
    }

    /** Whether a ref is a whole commit sha, which names something that never changes. */
    public static boolean isFullSha(String ref) {
        return ref != null && FULL_SHA.matcher(ref).matches();
    }

    /** A repo file's path (names separated by single slashes), each name encoded, or LINK_NOT_ALLOWED. */
    public static String filePath(String path) {
        if (path == null || path.isEmpty() || path.length() > MAX_PATH) {
            throw new GitHubException(GitHubException.Code.LINK_NOT_ALLOWED);
        }
        List<String> encoded = new ArrayList<>();
        for (String name : path.split("/", -1)) {
            // A name that decodes to . or .. (%2e%2e) or holds an encoded slash is refused too.
            String decoded = decodeOrNull(name);
            if (!isFileName(name) || (decoded != null && !isFileName(decoded))) {
                throw new GitHubException(GitHubException.Code.LINK_NOT_ALLOWED);
            }
            encoded.add(encode(name));
        }
        return String.join("/", encoded);
    }

    /**
     * One name of a path: not empty, not . or .., no slash, backslash or control character, and no half of a
     * character (a lone surrogate, which encodeURIComponent refuses and UTF-8 can't hold).
     */
    static boolean isFileName(String name) {
        if (name == null || name.isEmpty() || name.length() > MAX_NAME || name.equals(".") || name.equals("..")) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7F || c == '/' || c == '\\') {
                return false;
            }
            if (Character.isHighSurrogate(c) && i + 1 < name.length() && Character.isLowSurrogate(name.charAt(i + 1))) {
                i++;
            } else if (Character.isSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    /** encodeURIComponent: UTF-8, upper-case hex, and the unreserved characters left as they are. */
    public static String encode(String text) {
        StringBuilder out = new StringBuilder();
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            if (c < 0x80 && UNRESERVED.indexOf(c) >= 0) {
                out.append(c);
            } else {
                out.append('%').append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xF, 16)))
                        .append(Character.toUpperCase(Character.forDigit(b & 0xF, 16)));
            }
        }
        return out.toString();
    }

    /**
     * decodeURIComponent, or null where it would throw: a % not followed by two hex digits, or bytes that
     * aren't UTF-8. A plus sign stays a plus sign.
     */
    public static String decodeOrNull(String text) {
        if (text.indexOf('%') < 0) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c != '%') {
                if (!flush(bytes, out)) {
                    return null;
                }
                out.append(c);
                i++;
                continue;
            }
            if (i + 2 >= text.length()) {
                return null;
            }
            int high = hex(text.charAt(i + 1));
            int low = hex(text.charAt(i + 2));
            if (high < 0 || low < 0) {
                return null;
            }
            bytes.write((high << 4) | low);
            i += 3;
        }
        return flush(bytes, out) ? out.toString() : null;
    }

    // One ASCII hex digit's value, or -1 (Character.digit would also take other scripts' digits).
    private static int hex(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        return -1;
    }

    // Turns the bytes gathered from %XX codes into text, refusing bytes that aren't UTF-8.
    private static boolean flush(ByteArrayOutputStream bytes, StringBuilder out) {
        if (bytes.size() == 0) {
            return true;
        }
        try {
            out.append(StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())));
        } catch (CharacterCodingException e) {
            return false;
        }
        bytes.reset();
        return true;
    }
}
