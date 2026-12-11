package com.geomis.notify;

import jakarta.persistence.*;

import java.io.Serializable;
import java.util.Objects;

@Entity
@Table(name = "notification_rule")
@IdClass(NotificationRule.Key.class)
public class NotificationRule {
    public static class Key implements Serializable {
        private String event;
        private String channel;

        public Key() {}

        public Key(String event, String channel) {
            this.event = event;
            this.channel = channel;
        }

        @Override public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(event, k.event) && Objects.equals(channel, k.channel);
        }

        @Override public int hashCode() { return Objects.hash(event, channel); }
    }

    @Id private String event;
    @Id private String channel;
    @Column(nullable = false) private boolean enabled;

    protected NotificationRule() {}

    public NotificationRule(String event, String channel, boolean enabled) {
        this.event = event;
        this.channel = channel;
        this.enabled = enabled;
    }

    public String getEvent() { return event; }
    public String getChannel() { return channel; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
