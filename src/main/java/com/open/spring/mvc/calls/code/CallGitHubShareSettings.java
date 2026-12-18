package com.open.spring.mvc.calls.code;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Code by link and the pull request walkthrough (calls.github.*, beside github-kit's own GitHubProperties):
 * how many GitHub reads one person may ask for a minute, and how much of a file or a pull request a call reads.
 */
@Component
@ConfigurationProperties(prefix = "calls.github")
public class CallGitHubShareSettings {

    /** GET /api/github/file and /api/github/pull a person may ask for in a minute (429 SLOW_DOWN past it). */
    private int personPerMinute = 20;
    /** The biggest file Code by link reads; a bigger one is GITHUB_FILE_TOO_BIG. */
    private int fileMaxKb = 256;
    /** The most lines a shared file sends, around the lines the link chose. */
    private int fileWindowLines = 300;
    /** The most files a walkthrough shows; the rest are counted in moreFiles. */
    private int prMaxFiles = 40;
    /** A file's patch is cut here (and marked truncated). */
    private int patchMaxKb = 64;

    public int getPersonPerMinute() {
        return personPerMinute;
    }

    public void setPersonPerMinute(int personPerMinute) {
        this.personPerMinute = personPerMinute;
    }

    public int getFileMaxKb() {
        return fileMaxKb;
    }

    public void setFileMaxKb(int fileMaxKb) {
        this.fileMaxKb = fileMaxKb;
    }

    public int getFileWindowLines() {
        return fileWindowLines;
    }

    public void setFileWindowLines(int fileWindowLines) {
        this.fileWindowLines = fileWindowLines;
    }

    public int getPrMaxFiles() {
        return prMaxFiles;
    }

    public void setPrMaxFiles(int prMaxFiles) {
        this.prMaxFiles = prMaxFiles;
    }

    public int getPatchMaxKb() {
        return patchMaxKb;
    }

    public void setPatchMaxKb(int patchMaxKb) {
        this.patchMaxKb = patchMaxKb;
    }
}
