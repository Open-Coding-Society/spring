package com.open.spring.mvc.calls.code;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Our site on the TV (calls.sites.*). */
@Component
@ConfigurationProperties(prefix = "calls.sites")
public class CallSiteSettings {

    /** Off answers 404 SITE_OFF and hides the panel. */
    private boolean enabled = true;
    /** Students may start a site too (moderators and the presenter on stage always may). */
    private boolean students = false;
    /** More hosts a TV may frame, comma-separated: host or host:port (http only for localhost or 127.0.0.1). */
    private String extraHosts = "";
    /** A TV that hasn't loaded the site after this many seconds keeps the room screen (SITE_CANT_FRAME). */
    private int loadSeconds = 8;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isStudents() {
        return students;
    }

    public void setStudents(boolean students) {
        this.students = students;
    }

    public String getExtraHosts() {
        return extraHosts;
    }

    public void setExtraHosts(String extraHosts) {
        this.extraHosts = extraHosts;
    }

    /** extra-hosts as SiteRules reads it. */
    public List<String> hosts() {
        return SiteRules.hosts(extraHosts);
    }

    public int getLoadSeconds() {
        return loadSeconds;
    }

    public void setLoadSeconds(int loadSeconds) {
        this.loadSeconds = loadSeconds;
    }
}
