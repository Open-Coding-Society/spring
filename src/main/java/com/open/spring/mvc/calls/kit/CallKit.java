package com.open.spring.mvc.calls.kit;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Every feature's extension of calls, found by type: the room envelope's sections, the TV feed's
 * sections, relay channels, membership and join rules, supervision sources, settings, service kinds,
 * pass guards and names for people with no account. The call classes read them from here each time, so a feature only adds a @Component
 * and nothing is looked up while the beans are still being made. A test adds its beans with add().
 */
@Component
public class CallKit {

    private final ListableBeanFactory beans; // null in a test
    private final List<Object> added = new CopyOnWriteArrayList<>();

    @Autowired
    public CallKit(ListableBeanFactory beans) {
        this.beans = beans;
    }

    /** A kit with no Spring beans, for tests: they add() what their feature brings. */
    public CallKit() {
        this.beans = null;
    }

    /** Adds a feature's bean by hand, as a test does; it counts as a bean of every type it implements. */
    public CallKit add(Object bean) {
        added.add(bean);
        return this;
    }

    /** Every bean of this type, Spring's in their @Order, then the ones added by hand. */
    public <T> List<T> all(Class<T> type) {
        List<T> found = new ArrayList<>();
        if (beans != null) {
            beans.getBeanProvider(type).orderedStream().forEach(found::add);
        }
        added.stream().filter(type::isInstance).map(type::cast).forEach(found::add);
        return found;
    }

    public List<CallRoomStateSection> sections() {
        return all(CallRoomStateSection.class);
    }

    public List<CallDisplayFeedSection> feedSections() {
        return all(CallDisplayFeedSection.class);
    }

    public List<CallMembershipRule> membershipRules() {
        return all(CallMembershipRule.class);
    }

    public List<CallJoinRule> joinRules() {
        return all(CallJoinRule.class);
    }

    public List<CallSupervisionSource> supervisionSources() {
        return all(CallSupervisionSource.class);
    }

    public List<CallFeatureSetting> settings() {
        return all(CallFeatureSetting.class);
    }

    public List<CallPassGuard> passGuards() {
        return all(CallPassGuard.class);
    }

    public List<CallDisplayRoomPass> displayRoomPasses() {
        return all(CallDisplayRoomPass.class);
    }

    public List<CallParticipantName> participantNames() {
        return all(CallParticipantName.class);
    }

    /** The relay channel with this name, if a feature registered one. */
    public Optional<CallRelayChannel> channel(String name) {
        return all(CallRelayChannel.class).stream().filter(channel -> channel.name().equals(name)).findFirst();
    }
}
