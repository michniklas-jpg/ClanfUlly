package de.clans;

import org.bukkit.Location;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

final class Clan {

    enum Role {
        OWNER("Leader"), ADMIN("Co-Leader"), MEMBER("Mitglied");

        final String label;

        Role(String label) {
            this.label = label;
        }
    }

    String name;
    String tag;
    UUID owner;
    final Map<UUID, Role> members = new LinkedHashMap<>();
    String description = "";
    String motd = "";
    boolean open = false;
    boolean friendlyFire = false;
    Location home;
    int kills;
    int wins;
    long created = System.currentTimeMillis();

    Clan(String name, String tag, UUID owner) {
        this.name = name;
        this.tag = tag;
        this.owner = owner;
        members.put(owner, Role.OWNER);
    }

    String key() {
        return name.toLowerCase(java.util.Locale.ROOT);
    }

    boolean isLead(UUID u) {
        Role r = members.get(u);
        return r == Role.OWNER || r == Role.ADMIN;
    }
}
