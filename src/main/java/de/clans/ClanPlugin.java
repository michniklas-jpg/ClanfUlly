package de.clans;

import de.clans.Clan.Role;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.chat.hover.content.Text;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public final class ClanPlugin extends JavaPlugin implements Listener, TabExecutor {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]+");
    private static final Pattern TAG = Pattern.compile("[A-Za-z0-9]{2,5}");

    private static final List<String> SUBS = Arrays.asList(
            "help", "menu", "fight", "create", "disband", "invite", "invites", "accept", "deny", "leave", "kick", "promote",
            "demote", "transfer", "sethome", "home", "delhome", "settings", "info", "list", "members", "chat",
            "rename", "tag", "description", "motd", "join", "top");

    private final Map<String, Clan> clans = new LinkedHashMap<>();
    private final Map<UUID, Clan> byPlayer = new HashMap<>();
    /** Spieler -> (Clan-Schl\u00fcssel -> Ablaufzeit) */
    private final Map<UUID, Map<String, Long>> invites = new HashMap<>();
    private final Set<UUID> chatToggle = new HashSet<>();
    private final Map<UUID, BukkitTask> warmups = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Map<UUID, String> pendingTransfer = new HashMap<>();
    private final Map<String, Fight> fights = new HashMap<>();
    /** Ziel-Clan-Schl\u00fcssel -> (Herausforderer-Schl\u00fcssel -> Ablaufzeit) */
    private final Map<String, Map<String, Long>> challenges = new HashMap<>();
    private File dataFile;

    private static final class Fight {
        Clan a;
        Clan b;
        int sa;
        int sb;
        long end;
        long total;
        BossBar bar;
        BukkitTask task;
        boolean arena;
        long startAt;
        final Map<UUID, Clan> part = new HashMap<>();
        final Map<UUID, Location> back = new HashMap<>();
        final Set<UUID> out = new HashSet<>();
    }

    private Location arena1;
    private Location arena2;
    private final Map<UUID, Location> respawnBack = new HashMap<>();
    private final Map<UUID, Location> pendingReturn = new HashMap<>();

    Clan clanOf(UUID u) {
        return byPlayer.get(u);
    }

    // ------------------------------------------------------------------
    // Start / Stop
    // ------------------------------------------------------------------

    @Override
    public void onEnable() {
        saveDefaultConfig();
        dataFile = new File(getDataFolder(), "clans.yml");
        load();
        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("clan") != null) {
            getCommand("clan").setExecutor(this);
            getCommand("clan").setTabCompleter(this);
        }
        if (getCommand("cc") != null) {
            getCommand("cc").setExecutor(this);
            getCommand("cc").setTabCompleter(this);
        }
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new ClanExpansion(this).register();
            getLogger().info("PlaceholderAPI gefunden: %clan_...% Platzhalter aktiv.");
        }
        getLogger().info(clans.size() + " Clans geladen.");
    }

    @Override
    public void onDisable() {
        for (Fight f : new ArrayList<>(fights.values())) {
            if (f.task != null) f.task.cancel();
            if (f.bar != null) f.bar.removeAll();
        }
        fights.clear();
        save();
    }

    // ------------------------------------------------------------------
    // Speichern / Laden
    // ------------------------------------------------------------------

    private void load() {
        clans.clear();
        byPlayer.clear();
        if (!dataFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        arena1 = readLoc(y.getConfigurationSection("arena.1"));
        arena2 = readLoc(y.getConfigurationSection("arena.2"));
        ConfigurationSection root = y.getConfigurationSection("clans");
        if (root == null) return;
        for (String key : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(key);
            if (s == null) continue;
            try {
                UUID owner = UUID.fromString(s.getString("owner", ""));
                Clan c = new Clan(s.getString("name", key), s.getString("tag", "CLAN"), owner);
                c.description = s.getString("description", "");
                c.motd = s.getString("motd", "");
                c.open = s.getBoolean("open", false);
                c.friendlyFire = s.getBoolean("friendly-fire", false);
                c.kills = s.getInt("kills", 0);
                c.wins = s.getInt("wins", 0);
                c.created = s.getLong("created", System.currentTimeMillis());
                ConfigurationSection h = s.getConfigurationSection("home");
                if (h != null) {
                    World w = Bukkit.getWorld(h.getString("world", ""));
                    if (w != null) {
                        c.home = new Location(w, h.getDouble("x"), h.getDouble("y"), h.getDouble("z"),
                                (float) h.getDouble("yaw"), (float) h.getDouble("pitch"));
                    }
                }
                c.members.clear();
                ConfigurationSection m = s.getConfigurationSection("members");
                if (m != null) {
                    for (String u : m.getKeys(false)) {
                        try {
                            c.members.put(UUID.fromString(u), Role.valueOf(m.getString(u, "MEMBER")));
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                }
                if (!c.members.containsKey(owner)) c.members.put(owner, Role.OWNER);
                clans.put(c.key(), c);
                for (UUID u : c.members.keySet()) byPlayer.put(u, c);
            } catch (Exception ex) {
                getLogger().warning("Clan '" + key + "' konnte nicht geladen werden: " + ex);
            }
        }
    }

    private static void saveLoc(YamlConfiguration y, String path, Location l) {
        if (l == null || l.getWorld() == null) return;
        y.set(path + ".world", l.getWorld().getName());
        y.set(path + ".x", l.getX());
        y.set(path + ".y", l.getY());
        y.set(path + ".z", l.getZ());
        y.set(path + ".yaw", l.getYaw());
        y.set(path + ".pitch", l.getPitch());
    }

    private static Location readLoc(ConfigurationSection s) {
        if (s == null) return null;
        World w = Bukkit.getWorld(s.getString("world", ""));
        if (w == null) return null;
        return new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"), (float) s.getDouble("yaw"), (float) s.getDouble("pitch"));
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Clan c : clans.values()) {
            String p = "clans." + c.key() + ".";
            y.set(p + "name", c.name);
            y.set(p + "tag", c.tag);
            y.set(p + "owner", c.owner.toString());
            y.set(p + "description", c.description);
            y.set(p + "motd", c.motd);
            y.set(p + "open", c.open);
            y.set(p + "friendly-fire", c.friendlyFire);
            y.set(p + "kills", c.kills);
            y.set(p + "wins", c.wins);
            y.set(p + "created", c.created);
            if (c.home != null && c.home.getWorld() != null) {
                y.set(p + "home.world", c.home.getWorld().getName());
                y.set(p + "home.x", c.home.getX());
                y.set(p + "home.y", c.home.getY());
                y.set(p + "home.z", c.home.getZ());
                y.set(p + "home.yaw", c.home.getYaw());
                y.set(p + "home.pitch", c.home.getPitch());
            }
            for (Map.Entry<UUID, Role> e : c.members.entrySet()) {
                y.set(p + "members." + e.getKey(), e.getValue().name());
            }
        }
        saveLoc(y, "arena.1", arena1);
        saveLoc(y, "arena.2", arena2);
        try {
            getDataFolder().mkdirs();
            y.save(dataFile);
        } catch (IOException ex) {
            getLogger().warning("clans.yml konnte nicht gespeichert werden: " + ex);
        }
    }

    // ------------------------------------------------------------------
    // Hilfen
    // ------------------------------------------------------------------

    private static final Pattern HEX = Pattern.compile("&#([A-Fa-f0-9]{6})");

    /** & Farbcodes und &#RRGGBB Hex-Farben. */
    static String color(String s) {
        java.util.regex.Matcher m = HEX.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            StringBuilder rep = new StringBuilder("&x");
            for (char ch : m.group(1).toCharArray()) rep.append('&').append(ch);
            m.appendReplacement(sb, rep.toString());
        }
        m.appendTail(sb);
        return ChatColor.translateAlternateColorCodes('&', sb.toString());
    }

    static String strip(String s) {
        return ChatColor.stripColor(color(s));
    }

    private String prefix() {
        return color(getConfig().getString("prefix", "&8[&6Clan&8] &7"));
    }

    private void msg(CommandSender to, String text) {
        to.sendMessage(prefix() + color(text));
    }

    private void err(CommandSender to, String text) {
        to.sendMessage(prefix() + ChatColor.RED + color(text));
    }

    private void tell(Clan c, String text) {
        for (UUID u : c.members.keySet()) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) msg(p, text);
        }
    }

    private String nameOf(UUID u) {
        OfflinePlayer op = Bukkit.getOfflinePlayer(u);
        return op.getName() == null ? u.toString().substring(0, 8) : op.getName();
    }

    private UUID findMember(Clan c, String name) {
        for (UUID u : c.members.keySet()) {
            if (nameOf(u).equalsIgnoreCase(name)) return u;
        }
        return null;
    }

    private Clan clanByName(String name) {
        return clans.get(name.toLowerCase(Locale.ROOT));
    }

    private String tagValue(String raw) {
        return raw.contains("&") ? raw : "&6&l" + raw.toUpperCase(Locale.ROOT);
    }

    private boolean tagTaken(String tag, Clan except) {
        for (Clan c : clans.values()) {
            if (c != except && strip(c.tag).equalsIgnoreCase(strip(tag))) return true;
        }
        return false;
    }

    private String validName(String n) {
        int min = getConfig().getInt("name-min", 3);
        int max = getConfig().getInt("name-max", 16);
        if (n.length() < min || n.length() > max) return "Der Name muss " + min + "-" + max + " Zeichen lang sein.";
        if (!NAME.matcher(n).matches()) return "Erlaubt sind nur Buchstaben, Zahlen und _.";
        return null;
    }

    private void removeClan(Clan c) {
        Fight fl = fights.get(c.key());
        if (fl != null) endFight(fl, fl.a == c ? fl.b : fl.a, c.name + " wurde aufgel\u00f6st");
        challenges.remove(c.key());
        clans.remove(c.key());
        for (UUID u : new ArrayList<>(c.members.keySet())) {
            byPlayer.remove(u);
            chatToggle.remove(u);
        }
    }

    // ------------------------------------------------------------------
    // Befehle
    // ------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("cc")) {
            if (!(sender instanceof Player p)) {
                sender.sendMessage("Nur f\u00fcr Spieler.");
                return true;
            }
            chat(p, args);
            return true;
        }
        if (args.length == 0 && sender instanceof Player mp) {
            openMenu(mp);
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            help(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String[] rest = Arrays.copyOfRange(args, 1, args.length);

        if (sub.equals("forcedisband")) {
            if (!sender.hasPermission("clan.admin")) {
                err(sender, "Daf\u00fcr fehlt dir die Berechtigung.");
                return true;
            }
            if (rest.length < 1) {
                err(sender, "/clan forcedisband <Clan>");
                return true;
            }
            Clan c = clanByName(rest[0]);
            if (c == null) {
                err(sender, "Diesen Clan gibt es nicht.");
                return true;
            }
            tell(c, "&cDein Clan wurde von einem Admin aufgel\u00f6st.");
            removeClan(c);
            save();
            msg(sender, "Clan &e" + c.name + " &7wurde gel\u00f6scht.");
            return true;
        }
        if (sub.equals("info") && !(sender instanceof Player) && rest.length == 1) {
            Clan c = clanByName(rest[0]);
            if (c == null) err(sender, "Diesen Clan gibt es nicht.");
            else info(sender, c);
            return true;
        }
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Nur f\u00fcr Spieler.");
            return true;
        }

        switch (sub) {
            case "menu", "gui" -> openMenu(p);
            case "fight", "war" -> fightCmd(p, rest);
            case "arena" -> arena(p, rest);
            case "create" -> create(p, rest);
            case "disband" -> disband(p, rest);
            case "invite" -> invite(p, rest);
            case "invites" -> listInvites(p);
            case "accept" -> accept(p, rest);
            case "deny" -> deny(p, rest);
            case "leave" -> leave(p);
            case "kick" -> kick(p, rest);
            case "promote" -> promote(p, rest, true);
            case "demote" -> promote(p, rest, false);
            case "transfer" -> transfer(p, rest);
            case "sethome" -> setHome(p);
            case "home" -> home(p);
            case "delhome" -> delHome(p);
            case "settings" -> settings(p);
            case "info" -> {
                Clan c = rest.length > 0 ? clanByName(rest[0]) : byPlayer.get(p.getUniqueId());
                if (c == null) err(p, rest.length > 0 ? "Diesen Clan gibt es nicht." : "Du bist in keinem Clan.");
                else info(p, c);
            }
            case "list" -> list(p);
            case "members" -> members(p, rest);
            case "chat" -> chat(p, rest);
            case "rename" -> rename(p, rest);
            case "tag" -> tag(p, rest);
            case "description", "desc" -> description(p, rest);
            case "motd" -> motd(p, rest);
            case "join" -> join(p, rest);
            case "top" -> top(p);
            default -> err(p, "Unbekannter Befehl. Mit &e/clan help &cbekommst du alle Befehle.");
        }
        return true;
    }

    private void help(CommandSender s) {
        s.sendMessage(color("&8&m          &r &6&lClan-Befehle &8&m          "));
        String[][] h = {
                {"", "Men\u00fc \u00f6ffnen (auch /clan menu)"},
                {"fight <Clan> | accept | deny | stop | status | join", "Clan-Kampf in der Arena"},
                {"arena set <1|2>", "Arena-Spawns setzen (Admin)"},
                {"create <Name> [Tag]", "Clan gr\u00fcnden"},
                {"disband", "Clan aufl\u00f6sen (Leader)"},
                {"invite <Spieler>", "Spieler einladen"},
                {"invites", "Offene Einladungen"},
                {"accept [Clan]", "Einladung annehmen"},
                {"deny [Clan]", "Einladung ablehnen"},
                {"join <Clan>", "Offenem Clan beitreten"},
                {"leave", "Clan verlassen"},
                {"kick <Spieler>", "Mitglied rauswerfen"},
                {"promote / demote <Spieler>", "Co-Leader ernennen/entfernen"},
                {"transfer <Spieler>", "Leader \u00fcbergeben"},
                {"sethome / home / delhome", "Clan-Home"},
                {"settings", "Einstellungen (Men\u00fc)"},
                {"info [Clan]", "Clan-Infos"},
                {"members [Clan]", "Mitgliederliste"},
                {"list", "Alle Clans"},
                {"top", "Beste Clans (Kills)"},
                {"chat [Nachricht]", "Clan-Chat (auch /cc)"},
                {"rename <Name>", "Clan umbenennen"},
                {"tag <Tag>", "K\u00fcrzel \u00e4ndern"},
                {"description <Text>", "Beschreibung setzen"},
                {"motd <Text>", "Nachricht beim Joinen"},
        };
        for (String[] e : h) s.sendMessage(color("&e/clan " + e[0] + " &8- &7" + e[1]));
    }

    private void create(Player p, String[] a) {
        if (byPlayer.containsKey(p.getUniqueId())) {
            err(p, "Du bist schon in einem Clan.");
            return;
        }
        if (a.length < 1) {
            err(p, "/clan create <Name> [Tag]");
            return;
        }
        String bad = validName(a[0]);
        if (bad != null) {
            err(p, bad);
            return;
        }
        if (clanByName(a[0]) != null) {
            err(p, "Diesen Namen gibt es schon.");
            return;
        }
        String tag = a.length > 1 ? a[1] : a[0].substring(0, Math.min(4, a[0].length()));
        if (!TAG.matcher(strip(tag)).matches()) {
            err(p, "Das K\u00fcrzel braucht 2-5 Buchstaben/Zahlen (Farbcodes mit & sind erlaubt).");
            return;
        }
        if (tagTaken(tag, null)) {
            err(p, "Dieses K\u00fcrzel ist schon vergeben.");
            return;
        }
        Clan c = new Clan(a[0], tagValue(tag), p.getUniqueId());
        clans.put(c.key(), c);
        byPlayer.put(p.getUniqueId(), c);
        save();
        Bukkit.broadcastMessage(prefix() + color("&e" + p.getName() + " &7hat den Clan &6" + c.name + " &8[&e" + c.tag + "&8] &7gegr\u00fcndet!"));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
    }

    private void disband(Player p, String[] a) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        if (!c.owner.equals(p.getUniqueId())) {
            err(p, "Nur der Leader kann den Clan aufl\u00f6sen.");
            return;
        }
        if (a.length < 1 || !a[0].equalsIgnoreCase("confirm")) {
            err(p, "Wirklich aufl\u00f6sen? Gib &e/clan disband confirm &cein.");
            return;
        }
        tell(c, "&cDer Clan wurde vom Leader aufgel\u00f6st.");
        removeClan(c);
        save();
        Bukkit.broadcastMessage(prefix() + color("&7Der Clan &e" + c.name + " &7wurde aufgel\u00f6st."));
    }

    private void invite(Player p, String[] a) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        if (!c.isLead(p.getUniqueId())) {
            err(p, "Nur Leader und Co-Leader d\u00fcrfen einladen.");
            return;
        }
        if (a.length < 1) {
            err(p, "/clan invite <Spieler>");
            return;
        }
        Player t = Bukkit.getPlayerExact(a[0]);
        if (t == null) {
            err(p, "Dieser Spieler ist nicht online.");
            return;
        }
        if (byPlayer.containsKey(t.getUniqueId())) {
            err(p, t.getName() + " ist schon in einem Clan.");
            return;
        }
        if (c.members.size() >= getConfig().getInt("max-members", 20)) {
            err(p, "Dein Clan ist voll.");
            return;
        }
        long secs = getConfig().getLong("invite-expire-seconds", 60);
        invites.computeIfAbsent(t.getUniqueId(), k -> new HashMap<>()).put(c.key(), System.currentTimeMillis() + secs * 1000L);
        msg(p, "Du hast &e" + t.getName() + " &7eingeladen.");
        TextComponent line = new TextComponent(prefix() + color("&7Einladung vom Clan &6" + c.name + "&7! "));
        TextComponent yes = new TextComponent(color("&a&l[ANNEHMEN]"));
        yes.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/clan accept " + c.name));
        yes.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new Text("Klicken zum Beitreten")));
        TextComponent no = new TextComponent(color(" &c&l[ABLEHNEN]"));
        no.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/clan deny " + c.name));
        no.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new Text("Klicken zum Ablehnen")));
        line.addExtra(yes);
        line.addExtra(no);
        t.spigot().sendMessage(line);
        t.playSound(t.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
    }

    /** G\u00fcltige Einladungen eines Spielers (abgelaufene werden entfernt). */
    private List<Clan> validInvites(UUID u) {
        Map<String, Long> m = invites.get(u);
        List<Clan> out = new ArrayList<>();
        if (m == null) return out;
        long now = System.currentTimeMillis();
        m.entrySet().removeIf(e -> e.getValue() < now || clans.get(e.getKey()) == null);
        for (String k : m.keySet()) out.add(clans.get(k));
        return out;
    }

    private void listInvites(Player p) {
        List<Clan> l = validInvites(p.getUniqueId());
        if (l.isEmpty()) {
            msg(p, "Du hast keine offenen Einladungen.");
            return;
        }
        msg(p, "&6Offene Einladungen:");
        for (Clan c : l) p.sendMessage(color("&8 - &e" + c.name + " &8[&7" + c.tag + "&8] &7(/clan accept " + c.name + ")"));
    }

    private Clan pickInvite(Player p, String[] a) {
        List<Clan> l = validInvites(p.getUniqueId());
        if (l.isEmpty()) {
            err(p, "Du hast keine offenen Einladungen.");
            return null;
        }
        if (a.length > 0) {
            for (Clan c : l) if (c.name.equalsIgnoreCase(a[0])) return c;
            err(p, "Von diesem Clan hast du keine Einladung.");
            return null;
        }
        if (l.size() == 1) return l.get(0);
        err(p, "Du hast mehrere Einladungen. Nutze &e/clan accept <Clan>&c.");
        return null;
    }

    private void accept(Player p, String[] a) {
        if (byPlayer.containsKey(p.getUniqueId())) {
            err(p, "Du bist schon in einem Clan.");
            return;
        }
        Clan c = pickInvite(p, a);
        if (c == null) return;
        joinClan(p, c);
    }

    private void joinClan(Player p, Clan c) {
        if (c.members.size() >= getConfig().getInt("max-members", 20)) {
            err(p, "Dieser Clan ist voll.");
            return;
        }
        c.members.put(p.getUniqueId(), Role.MEMBER);
        byPlayer.put(p.getUniqueId(), c);
        invites.remove(p.getUniqueId());
        save();
        tell(c, "&a" + p.getName() + " &7ist dem Clan beigetreten!");
        if (!c.motd.isEmpty()) msg(p, "&6MOTD: &f" + c.motd);
    }

    private void deny(Player p, String[] a) {
        Clan c = pickInvite(p, a);
        if (c == null) return;
        Map<String, Long> m = invites.get(p.getUniqueId());
        if (m != null) m.remove(c.key());
        msg(p, "Einladung von &e" + c.name + " &7abgelehnt.");
        Player inviter = Bukkit.getPlayer(c.owner);
        if (inviter != null) msg(inviter, "&e" + p.getName() + " &7hat die Einladung abgelehnt.");
    }

    private void join(Player p, String[] a) {
        if (byPlayer.containsKey(p.getUniqueId())) {
            err(p, "Du bist schon in einem Clan.");
            return;
        }
        if (a.length < 1) {
            err(p, "/clan join <Clan>");
            return;
        }
        Clan c = clanByName(a[0]);
        if (c == null) {
            err(p, "Diesen Clan gibt es nicht.");
            return;
        }
        if (!c.open) {
            err(p, "Dieser Clan ist nur mit Einladung beitretbar.");
            return;
        }
        joinClan(p, c);
    }

    private void leave(Player p) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        if (c.owner.equals(p.getUniqueId())) {
            err(p, "Der Leader kann nicht gehen. Nutze &e/clan transfer &coder &e/clan disband&c.");
            return;
        }
        hideBar(c, p);
        c.members.remove(p.getUniqueId());
        byPlayer.remove(p.getUniqueId());
        chatToggle.remove(p.getUniqueId());
        save();
        msg(p, "Du hast den Clan &e" + c.name + " &7verlassen.");
        tell(c, "&c" + p.getName() + " &7hat den Clan verlassen.");
    }

    private void kick(Player p, String[] a) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        if (!c.isLead(p.getUniqueId())) {
            err(p, "Nur Leader und Co-Leader d\u00fcrfen kicken.");
            return;
        }
        if (a.length < 1) {
            err(p, "/clan kick <Spieler>");
            return;
        }
        UUID t = findMember(c, a[0]);
        if (t == null) {
            err(p, "Dieser Spieler ist nicht in deinem Clan.");
            return;
        }
        Role tr = c.members.get(t);
        Role mr = c.members.get(p.getUniqueId());
        if (t.equals(p.getUniqueId())) {
            err(p, "Dich selbst kannst du nicht kicken. Nutze /clan leave.");
            return;
        }
        if (tr == Role.OWNER || (tr == Role.ADMIN && mr != Role.OWNER)) {
            err(p, "Du darfst diesen Spieler nicht kicken.");
            return;
        }
        Player kicked = Bukkit.getPlayer(t);
        if (kicked != null) hideBar(c, kicked);
        c.members.remove(t);
        byPlayer.remove(t);
        chatToggle.remove(t);
        save();
        tell(c, "&c" + nameOf(t) + " &7wurde von &e" + p.getName() + " &7gekickt.");
        Player tp = Bukkit.getPlayer(t);
        if (tp != null) msg(tp, "&cDu wurdest aus dem Clan &e" + c.name + " &cgeworfen.");
    }

    private void promote(Player p, String[] a, boolean up) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        if (!c.owner.equals(p.getUniqueId())) {
            err(p, "Nur der Leader kann R\u00e4nge \u00e4ndern.");
            return;
        }
        if (a.length < 1) {
            err(p, up ? "/clan promote <Spieler>" : "/clan demote <Spieler>");
            return;
        }
        UUID t = findMember(c, a[0]);
        if (t == null) {
            err(p, "Dieser Spieler ist nicht in deinem Clan.");
            return;
        }
        Role r = c.members.get(t);
        if (up) {
            if (r != Role.MEMBER) {
                err(p, "Dieser Spieler ist schon Co-Leader oder Leader.");
                return;
            }
            c.members.put(t, Role.ADMIN);
            tell(c, "&e" + nameOf(t) + " &7ist jetzt &6Co-Leader&7.");
        } else {
            if (r != Role.ADMIN) {
                err(p, "Dieser Spieler ist kein Co-Leader.");
                return;
            }
            c.members.put(t, Role.MEMBER);
            tell(c, "&e" + nameOf(t) + " &7ist wieder normales Mitglied.");
        }
        save();
    }

    private void transfer(Player p, String[] a) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        if (!c.owner.equals(p.getUniqueId())) {
            err(p, "Nur der Leader kann den Clan \u00fcbergeben.");
            return;
        }
        if (a.length < 1) {
            err(p, "/clan transfer <Spieler>");
            return;
        }
        UUID t = findMember(c, a[0]);
        if (t == null || t.equals(p.getUniqueId())) {
            err(p, "W\u00e4hle ein anderes Clan-Mitglied.");
            return;
        }
        String want = nameOf(t);
        if (a.length < 2 || !a[1].equalsIgnoreCase("confirm")) {
            pendingTransfer.put(p.getUniqueId(), want);
            err(p, "Wirklich an &e" + want + " &c\u00fcbergeben? Gib &e/clan transfer " + want + " confirm &cein.");
            return;
        }
        c.owner = t;
        c.members.put(t, Role.OWNER);
        c.members.put(p.getUniqueId(), Role.ADMIN);
        pendingTransfer.remove(p.getUniqueId());
        save();
        tell(c, "&e" + want + " &7ist jetzt der neue &6Leader &7von &e" + c.name + "&7!");
    }

    private void setHome(Player p) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        if (!c.isLead(p.getUniqueId())) {
            err(p, "Nur Leader und Co-Leader d\u00fcrfen das Home setzen.");
            return;
        }
        c.home = p.getLocation().clone();
        save();
        tell(c, "&e" + p.getName() + " &7hat das Clan-Home gesetzt.");
    }

    private void delHome(Player p) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        if (!c.isLead(p.getUniqueId())) {
            err(p, "Nur Leader und Co-Leader d\u00fcrfen das Home l\u00f6schen.");
            return;
        }
        if (c.home == null) {
            err(p, "Es ist kein Home gesetzt.");
            return;
        }
        c.home = null;
        save();
        msg(p, "Clan-Home gel\u00f6scht.");
    }

    private void home(Player p) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        if (c.home == null || c.home.getWorld() == null) {
            err(p, "Dein Clan hat noch kein Home. Ein Leader setzt es mit &e/clan sethome&c.");
            return;
        }
        UUID id = p.getUniqueId();
        long cd = getConfig().getLong("home-cooldown-seconds", 30) * 1000L;
        Long last = cooldowns.get(id);
        if (last != null && System.currentTimeMillis() - last < cd && !p.hasPermission("clan.admin")) {
            long left = (cd - (System.currentTimeMillis() - last)) / 1000L + 1;
            err(p, "Bitte warte noch &e" + left + "s&c.");
            return;
        }
        BukkitTask old = warmups.remove(id);
        if (old != null) old.cancel();
        int warm = getConfig().getInt("home-warmup-seconds", 3);
        if (warm <= 0) {
            doTeleport(p, c);
            return;
        }
        msg(p, "Teleport in &e" + warm + " Sekunden&7. Nicht bewegen!");
        warmups.put(id, Bukkit.getScheduler().runTaskLater(this, () -> {
            warmups.remove(id);
            Clan now = byPlayer.get(id);
            if (p.isOnline() && now != null) doTeleport(p, now);
        }, warm * 20L));
    }

    private void doTeleport(Player p, Clan c) {
        if (c.home == null || c.home.getWorld() == null) return;
        p.teleport(c.home);
        cooldowns.put(p.getUniqueId(), System.currentTimeMillis());
        p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
        msg(p, "Willkommen am Clan-Home!");
    }

    private void info(CommandSender s, Clan c) {
        int online = 0;
        for (UUID u : c.members.keySet()) if (Bukkit.getPlayer(u) != null) online++;
        s.sendMessage(color("&8&m        &r &6&l" + c.name + " &8[&e" + c.tag + "&8] &8&m        "));
        s.sendMessage(color("&7Leader: &f" + nameOf(c.owner)));
        s.sendMessage(color("&7Mitglieder: &f" + c.members.size() + "&7/" + getConfig().getInt("max-members", 20)
                + " &8(&a" + online + " online&8)"));
        s.sendMessage(color("&7Kills: &f" + c.kills + " &8| &7Kampf-Siege: &f" + c.wins));
        s.sendMessage(color("&7Beitritt: " + (c.open ? "&aoffen" : "&cnur mit Einladung")
                + " &8| &7Friendly Fire: " + (c.friendlyFire ? "&can" : "&aaus")));
        s.sendMessage(color("&7Home: " + (c.home == null ? "&cnicht gesetzt" : "&agesetzt")));
        if (!c.description.isEmpty()) s.sendMessage(color("&7Beschreibung: &f" + c.description));
    }

    private void list(Player p) {
        if (clans.isEmpty()) {
            msg(p, "Es gibt noch keine Clans.");
            return;
        }
        List<Clan> l = new ArrayList<>(clans.values());
        l.sort((x, y) -> Integer.compare(y.members.size(), x.members.size()));
        msg(p, "&6Clans (&e" + l.size() + "&6):");
        int i = 0;
        for (Clan c : l) {
            if (i++ >= 20) break;
            p.sendMessage(color("&8 - &e" + c.name + " &8[&7" + c.tag + "&8] &7" + c.members.size() + " Mitglieder"
                    + (c.open ? " &a(offen)" : "")));
        }
    }

    private void members(Player p, String[] a) {
        Clan c = a.length > 0 ? clanByName(a[0]) : byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, a.length > 0 ? "Diesen Clan gibt es nicht." : "Du bist in keinem Clan.");
            return;
        }
        msg(p, "&6Mitglieder von &e" + c.name + "&6:");
        List<Map.Entry<UUID, Role>> l = new ArrayList<>(c.members.entrySet());
        l.sort((x, y) -> x.getValue().compareTo(y.getValue()));
        for (Map.Entry<UUID, Role> e : l) {
            boolean on = Bukkit.getPlayer(e.getKey()) != null;
            p.sendMessage(color((on ? "&a\u25cf " : "&7\u25cf ") + "&f" + nameOf(e.getKey()) + " &8- &7" + e.getValue().label));
        }
    }

    private void chat(Player p, String[] a) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        if (a.length == 0) {
            if (chatToggle.remove(p.getUniqueId())) msg(p, "Clan-Chat &causgeschaltet&7. Du schreibst wieder \u00f6ffentlich.");
            else {
                chatToggle.add(p.getUniqueId());
                msg(p, "Clan-Chat &aeingeschaltet&7. Alles, was du schreibst, sehen nur Clan-Mitglieder.");
            }
            return;
        }
        sendClanChat(p, c, String.join(" ", a));
    }

    private void sendClanChat(Player p, Clan c, String text) {
        String line = color("&8[&6Clan&8] &e" + p.getName() + " &8\u00bb &f") + (getConfig().getBoolean("allow-colors", true) ? color(text) : text);
        for (UUID u : c.members.keySet()) {
            Player m = Bukkit.getPlayer(u);
            if (m != null) m.sendMessage(line);
        }
        getLogger().info("[ClanChat " + c.name + "] " + p.getName() + ": " + text);
    }

    private void rename(Player p, String[] a) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null || !c.owner.equals(p.getUniqueId())) {
            err(p, "Nur der Leader kann den Clan umbenennen.");
            return;
        }
        if (a.length < 1) {
            err(p, "/clan rename <Name>");
            return;
        }
        String bad = validName(a[0]);
        if (bad != null) {
            err(p, bad);
            return;
        }
        Clan other = clanByName(a[0]);
        if (other != null && other != c) {
            err(p, "Diesen Namen gibt es schon.");
            return;
        }
        clans.remove(c.key());
        c.name = a[0];
        clans.put(c.key(), c);
        save();
        tell(c, "Der Clan hei\u00dft jetzt &6" + c.name + "&7.");
    }

    private void tag(Player p, String[] a) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null || !c.owner.equals(p.getUniqueId())) {
            err(p, "Nur der Leader kann das K\u00fcrzel \u00e4ndern.");
            return;
        }
        if (a.length < 1 || !TAG.matcher(strip(a[0])).matches()) {
            err(p, "/clan tag <2-5 Buchstaben/Zahlen> (Farbcodes mit & erlaubt, z.B. &6ABC)");
            return;
        }
        if (tagTaken(a[0], c)) {
            err(p, "Dieses K\u00fcrzel ist schon vergeben.");
            return;
        }
        c.tag = tagValue(a[0]);
        save();
        tell(c, "Das K\u00fcrzel ist jetzt &e" + c.tag + "&7.");
    }

    private void description(Player p, String[] a) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null || !c.isLead(p.getUniqueId())) {
            err(p, "Nur Leader und Co-Leader d\u00fcrfen die Beschreibung \u00e4ndern.");
            return;
        }
        String text = String.join(" ", a);
        if (text.length() > 80) {
            err(p, "Maximal 80 Zeichen.");
            return;
        }
        c.description = text;
        save();
        msg(p, text.isEmpty() ? "Beschreibung entfernt." : "Beschreibung gesetzt.");
    }

    private void motd(Player p, String[] a) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null || !c.isLead(p.getUniqueId())) {
            err(p, "Nur Leader und Co-Leader d\u00fcrfen die MOTD \u00e4ndern.");
            return;
        }
        String text = String.join(" ", a);
        if (text.length() > 100) {
            err(p, "Maximal 100 Zeichen.");
            return;
        }
        c.motd = text;
        save();
        msg(p, text.isEmpty() ? "MOTD entfernt." : "MOTD gesetzt.");
    }

    private void top(Player p) {
        if (clans.isEmpty()) {
            msg(p, "Es gibt noch keine Clans.");
            return;
        }
        List<Clan> l = new ArrayList<>(clans.values());
        l.sort((x, y) -> Integer.compare(y.kills, x.kills));
        msg(p, "&6Top-Clans nach Kills:");
        int i = 1;
        for (Clan c : l) {
            if (i > 10) break;
            p.sendMessage(color("&e" + i + ". &f" + c.name + " &8[&7" + c.tag + "&8] &7- &c" + c.kills + " Kills"));
            i++;
        }
    }

    // ------------------------------------------------------------------
    // Men\u00fcs
    // ------------------------------------------------------------------

    private static final class Menu implements InventoryHolder {
        private Inventory inv;
        private final Map<Integer, java.util.function.Consumer<InventoryClickEvent>> actions = new HashMap<>();

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(color(name));
        List<String> l = new ArrayList<>();
        for (String x : lore) l.add(color(x));
        meta.setLore(l);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack head(UUID u, String name, String... lore) {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        org.bukkit.inventory.meta.SkullMeta meta = (org.bukkit.inventory.meta.SkullMeta) it.getItemMeta();
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(u));
        meta.setDisplayName(color(name));
        List<String> l = new ArrayList<>();
        for (String x : lore) l.add(color(x));
        meta.setLore(l);
        it.setItemMeta(meta);
        return it;
    }

    private Menu menu(int rows, String title) {
        Menu m = new Menu();
        m.inv = Bukkit.createInventory(m, rows * 9, color(title));
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < rows * 9; i++) m.inv.setItem(i, pane);
        return m;
    }

    private void set(Menu m, int slot, ItemStack it, java.util.function.Consumer<InventoryClickEvent> action) {
        m.inv.setItem(slot, it);
        if (action != null) m.actions.put(slot, action);
    }

    private void later(Runnable r) {
        Bukkit.getScheduler().runTask(this, r);
    }

    private void back(Menu m, int slot, Player p) {
        set(m, slot, item(Material.ARROW, "&7Zur\u00fcck"), e -> later(() -> openMenu(p)));
    }

    /** Hauptmen\u00fc: ohne Clan die Start-Ansicht, sonst das Clan-Men\u00fc. */
    private void openMenu(Player p) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            openNoClan(p);
            return;
        }
        boolean lead = c.isLead(p.getUniqueId());
        boolean owner = c.owner.equals(p.getUniqueId());
        int online = 0;
        for (UUID u : c.members.keySet()) if (Bukkit.getPlayer(u) != null) online++;
        Menu m = menu(4, "&6&l" + c.name + " &8[&e" + c.tag + "&8]");

        set(m, 10, item(Material.PLAYER_HEAD, "&eMitglieder", "&7" + c.members.size() + " Mitglieder, &a" + online + " online", "", "&eKlicken zum \u00d6ffnen"),
                e -> later(() -> openMembers(p)));
        set(m, 11, item(lead ? Material.WRITABLE_BOOK : Material.GRAY_DYE, "&eSpieler einladen",
                lead ? "&7W\u00e4hle einen Online-Spieler." : "&cNur Leader/Co-Leader.", "", lead ? "&eKlicken zum \u00d6ffnen" : ""),
                lead ? e -> later(() -> openInvite(p)) : null);
        set(m, 12, item(Material.RED_BED, "&eClan-Home",
                c.home == null ? "&cNoch nicht gesetzt." : "&aGesetzt.", "", "&eKlick: &7Teleportieren",
                lead ? "&eShift-Klick: &7Home hier setzen" : ""),
                e -> {
                    if (e.isShiftClick() && lead) {
                        setHome(p);
                        later(() -> openMenu(p));
                    } else {
                        later(p::closeInventory);
                        later(() -> home(p));
                    }
                });
        set(m, 13, item(Material.BOOK, "&eClan-Infos",
                "&7Leader: &f" + nameOf(c.owner), "&7Kills: &f" + c.kills,
                "&7Beitritt: " + (c.open ? "&aoffen" : "&cnur Einladung"),
                "&7Friendly Fire: " + (c.friendlyFire ? "&can" : "&aaus"),
                c.description.isEmpty() ? "" : "&7" + c.description), null);
        set(m, 14, item(Material.GOLDEN_SWORD, "&eTop-Clans", "&7Rangliste nach Kills.", "", "&eKlicken zum \u00d6ffnen"),
                e -> later(() -> openTop(p)));
        boolean chatOn = chatToggle.contains(p.getUniqueId());
        set(m, 15, item(chatOn ? Material.LIME_DYE : Material.PAPER, "&eClan-Chat: " + (chatOn ? "&aan" : "&caus"),
                "&7An: alles, was du schreibst,", "&7sehen nur Clan-Mitglieder.", "", "&eKlicken zum Wechseln"),
                e -> {
                    chat(p, new String[0]);
                    later(() -> openMenu(p));
                });
        set(m, 16, item(lead ? Material.COMPARATOR : Material.GRAY_DYE, "&eEinstellungen",
                lead ? "&7Beitritt, Friendly Fire, Home." : "&cNur Leader/Co-Leader.", "", lead ? "&eKlicken zum \u00d6ffnen" : ""),
                lead ? e -> later(() -> openSettings(p)) : null);
        Fight cf = fights.get(c.key());
        set(m, 22, item(lead ? Material.DIAMOND_SWORD : Material.GRAY_DYE, "&cClan-Kampf",
                cf != null ? "&c\u2694 Kampf l\u00e4uft: &f" + cf.sa + " &8: &f" + cf.sb : (lead ? "&7Fordere einen anderen Clan heraus." : "&cNur Leader/Co-Leader."),
                "", lead ? "&eKlicken zum \u00d6ffnen" : ""),
                lead ? e -> later(() -> openFight(p)) : null);
        set(m, 31, item(Material.RED_WOOL, owner ? "&cLeader kann nicht gehen" : "&cClan verlassen",
                owner ? "&7\u00dcbergib erst mit /clan transfer." : "&7Shift-Klick zum Best\u00e4tigen."),
                owner ? null : e -> {
                    if (!e.isShiftClick()) return;
                    later(p::closeInventory);
                    later(() -> leave(p));
                });
        set(m, 35, item(Material.BARRIER, "&cSchlie\u00dfen"), e -> later(p::closeInventory));
        p.openInventory(m.inv);
    }

    private void openNoClan(Player p) {
        Menu m = menu(3, "&6&lClans");
        set(m, 10, item(Material.NAME_TAG, "&aClan gr\u00fcnden", "&7Gib im Chat ein:", "&e/clan create <Name> [Tag]", "", "&eKlicken zum Schlie\u00dfen"),
                e -> {
                    later(p::closeInventory);
                    later(() -> msg(p, "Gr\u00fcnde deinen Clan mit &e/clan create <Name> [Tag]"));
                });
        set(m, 13, item(Material.BOOK, "&eMeine Einladungen", "&7" + validInvites(p.getUniqueId()).size() + " offen", "", "&eKlicken zum \u00d6ffnen"),
                e -> later(() -> openClanList(p, true)));
        set(m, 16, item(Material.OAK_DOOR, "&eOffene Clans", "&7Clans, denen du direkt", "&7beitreten kannst.", "", "&eKlicken zum \u00d6ffnen"),
                e -> later(() -> openClanList(p, false)));
        set(m, 22, item(Material.BARRIER, "&cSchlie\u00dfen"), e -> later(p::closeInventory));
        p.openInventory(m.inv);
    }

    private void openClanList(Player p, boolean invitesOnly) {
        Menu m = menu(6, invitesOnly ? "&6&lMeine Einladungen" : "&6&lOffene Clans");
        List<Clan> l = new ArrayList<>();
        if (invitesOnly) l.addAll(validInvites(p.getUniqueId()));
        else for (Clan c : clans.values()) if (c.open) l.add(c);
        l.sort((x, y) -> Integer.compare(y.members.size(), x.members.size()));
        int slot = 0;
        for (Clan c : l) {
            if (slot >= 45) break;
            final Clan target = c;
            set(m, slot++, item(Material.SHIELD, "&e" + c.name + " &8[&7" + c.tag + "&8]",
                    "&7Leader: &f" + nameOf(c.owner), "&7Mitglieder: &f" + c.members.size(),
                    c.description.isEmpty() ? "" : "&7" + c.description, "", "&eKlicken zum Beitreten"),
                    e -> {
                        later(p::closeInventory);
                        later(() -> {
                            if (byPlayer.containsKey(p.getUniqueId())) err(p, "Du bist schon in einem Clan.");
                            else if (!invitesOnly && !target.open) err(p, "Dieser Clan ist nicht mehr offen.");
                            else joinClan(p, target);
                        });
                    });
        }
        if (l.isEmpty()) set(m, 22, item(Material.BARRIER, invitesOnly ? "&cKeine Einladungen" : "&cKeine offenen Clans"), null);
        set(m, 49, item(Material.ARROW, "&7Zur\u00fcck"), e -> later(() -> openMenu(p)));
        p.openInventory(m.inv);
    }

    private void openMembers(Player p) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            openMenu(p);
            return;
        }
        boolean owner = c.owner.equals(p.getUniqueId());
        boolean lead = c.isLead(p.getUniqueId());
        Menu m = menu(6, "&6Mitglieder &8\u00bb &0" + c.name);
        List<Map.Entry<UUID, Role>> l = new ArrayList<>(c.members.entrySet());
        l.sort((x, y) -> x.getValue().compareTo(y.getValue()));
        int slot = 0;
        for (Map.Entry<UUID, Role> en : l) {
            if (slot >= 45) break;
            final UUID u = en.getKey();
            final String name = nameOf(u);
            boolean on = Bukkit.getPlayer(u) != null;
            List<String> lore = new ArrayList<>();
            lore.add("&7Rang: &f" + en.getValue().label);
            lore.add(on ? "&aOnline" : "&7Offline");
            if (lead) {
                lore.add("");
                if (owner && en.getValue() == Role.MEMBER) lore.add("&eLinksklick: &7zum Co-Leader machen");
                if (owner && en.getValue() == Role.ADMIN) lore.add("&eRechtsklick: &7Co-Leader entfernen");
                if (en.getValue() != Role.OWNER && !u.equals(p.getUniqueId())) lore.add("&eShift-Rechtsklick: &cKicken");
            }
            set(m, slot++, head(u, (on ? "&a" : "&7") + name, lore.toArray(new String[0])), e -> {
                if (!lead) return;
                if (e.getClick() == org.bukkit.event.inventory.ClickType.LEFT) promote(p, new String[]{name}, true);
                else if (e.getClick() == org.bukkit.event.inventory.ClickType.RIGHT) promote(p, new String[]{name}, false);
                else if (e.getClick() == org.bukkit.event.inventory.ClickType.SHIFT_RIGHT) kick(p, new String[]{name});
                else return;
                later(() -> openMembers(p));
            });
        }
        set(m, 49, item(Material.ARROW, "&7Zur\u00fcck"), e -> later(() -> openMenu(p)));
        p.openInventory(m.inv);
    }

    private void openInvite(Player p) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null || !c.isLead(p.getUniqueId())) {
            openMenu(p);
            return;
        }
        Menu m = menu(6, "&6Spieler einladen");
        int slot = 0;
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (slot >= 45) break;
            if (byPlayer.containsKey(o.getUniqueId())) continue;
            final String name = o.getName();
            set(m, slot++, head(o.getUniqueId(), "&e" + name, "&7Kein Clan.", "", "&eKlicken zum Einladen"), e -> {
                invite(p, new String[]{name});
                later(() -> openInvite(p));
            });
        }
        if (slot == 0) set(m, 22, item(Material.BARRIER, "&cKein Spieler ohne Clan online"), null);
        set(m, 49, item(Material.ARROW, "&7Zur\u00fcck"), e -> later(() -> openMenu(p)));
        p.openInventory(m.inv);
    }

    private void openTop(Player p) {
        Menu m = menu(4, "&6&lTop-Clans");
        List<Clan> l = new ArrayList<>(clans.values());
        l.sort((x, y) -> Integer.compare(y.kills, x.kills));
        Material[] mats = {Material.GOLD_BLOCK, Material.IRON_BLOCK, Material.COPPER_BLOCK};
        int slot = 0;
        for (Clan c : l) {
            if (slot >= 27) break;
            set(m, slot, item(slot < 3 ? mats[slot] : Material.STONE, "&e#" + (slot + 1) + " &f" + c.name + " &8[&7" + c.tag + "&8]",
                    "&7Kills: &c" + c.kills, "&7Mitglieder: &f" + c.members.size()), null);
            slot++;
        }
        if (l.isEmpty()) set(m, 13, item(Material.BARRIER, "&cNoch keine Clans"), null);
        set(m, 31, item(Material.ARROW, "&7Zur\u00fcck"), e -> later(() -> openMenu(p)));
        p.openInventory(m.inv);
    }

    private void settings(Player p) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        if (!c.isLead(p.getUniqueId())) {
            err(p, "Nur Leader und Co-Leader d\u00fcrfen die Einstellungen \u00e4ndern.");
            return;
        }
        openSettings(p);
    }

    private void openSettings(Player p) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null || !c.isLead(p.getUniqueId())) {
            openMenu(p);
            return;
        }
        Menu m = menu(3, "&6Clan &8\u00bb &0Einstellungen");
        set(m, 10, item(c.open ? Material.LIME_DYE : Material.GRAY_DYE, "&eBeitritt: " + (c.open ? "&aoffen" : "&cnur Einladung"),
                "&7Offen: jeder kann mit", "&7/clan join beitreten.", "", "&eKlicken zum Wechseln"), e -> {
            c.open = !c.open;
            save();
            later(() -> openSettings(p));
        });
        set(m, 12, item(c.friendlyFire ? Material.IRON_SWORD : Material.SHIELD, "&eFriendly Fire: " + (c.friendlyFire ? "&can" : "&aaus"),
                "&7An: Clan-Mitglieder k\u00f6nnen", "&7sich gegenseitig schlagen.", "", "&eKlicken zum Wechseln"), e -> {
            c.friendlyFire = !c.friendlyFire;
            save();
            tell(c, "Friendly Fire ist jetzt " + (c.friendlyFire ? "&can" : "&aaus") + "&7.");
            later(() -> openSettings(p));
        });
        set(m, 14, item(Material.RED_BED, "&eClan-Home setzen", "&7Setzt das Home auf deine", "&7aktuelle Position.", "", "&eKlicken zum Setzen"), e -> {
            setHome(p);
            later(() -> openSettings(p));
        });
        set(m, 16, item(Material.BARRIER, "&cClan-Home l\u00f6schen", c.home == null ? "&7Kein Home gesetzt." : "&7Entfernt das aktuelle Home.", "", "&eKlicken zum L\u00f6schen"), e -> {
            delHome(p);
            later(() -> openSettings(p));
        });
        set(m, 22, item(Material.ARROW, "&7Zur\u00fcck"), e -> later(() -> openMenu(p)));
        p.openInventory(m.inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        if (e.getClickedInventory() == null || e.getClickedInventory() != e.getInventory()) return;
        java.util.function.Consumer<InventoryClickEvent> action = menu.actions.get(e.getRawSlot());
        if (action != null) action.accept(e);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    // ------------------------------------------------------------------
    // Clan-K\u00e4mpfe
    // ------------------------------------------------------------------

    private void hideBar(Clan c, Player p) {
        Fight f = fights.get(c.key());
        if (f != null && f.bar != null) f.bar.removePlayer(p);
    }

    private int onlineCount(Clan c) {
        int n = 0;
        for (UUID u : c.members.keySet()) if (Bukkit.getPlayer(u) != null) n++;
        return n;
    }

    private void fightCmd(Player p, String[] a) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            err(p, "Du bist in keinem Clan.");
            return;
        }
        String sub = a.length == 0 ? "status" : a[0].toLowerCase(Locale.ROOT);
        if (sub.equals("status")) {
            fightStatus(p, c);
            return;
        }
        if (sub.equals("join")) {
            fightJoin(p, c);
            return;
        }
        if (!c.isLead(p.getUniqueId())) {
            err(p, "Nur Leader und Co-Leader d\u00fcrfen K\u00e4mpfe verwalten.");
            return;
        }
        String[] rest = a.length > 1 ? Arrays.copyOfRange(a, 1, a.length) : new String[0];
        switch (sub) {
            case "accept" -> fightAccept(p, c, rest);
            case "deny" -> fightDeny(p, c, rest);
            case "stop", "surrender" -> fightStop(p, c);
            default -> fightChallenge(p, c, a[0]);
        }
    }

    private void fightStatus(Player p, Clan c) {
        Fight f = fights.get(c.key());
        if (f == null) {
            msg(p, "Dein Clan k\u00e4mpft gerade nicht. Fordere einen Clan mit &e/clan fight <Clan> &7heraus.");
            return;
        }
        long left = Math.max(0, (f.end - System.currentTimeMillis()) / 1000L);
        msg(p, "&c\u2694 &e" + f.a.name + " &f" + f.sa + " &8: &f" + f.sb + " &e" + f.b.name + " &8| &7noch &f"
                + String.format("%d:%02d", left / 60, left % 60));
    }

    private void fightChallenge(Player p, Clan c, String name) {
        Clan t = clanByName(name);
        if (t == null) {
            err(p, "Diesen Clan gibt es nicht.");
            return;
        }
        if (t == c) {
            err(p, "Du kannst nicht gegen deinen eigenen Clan k\u00e4mpfen.");
            return;
        }
        if (fights.containsKey(c.key())) {
            err(p, "Dein Clan k\u00e4mpft schon.");
            return;
        }
        if (fights.containsKey(t.key())) {
            err(p, "Dieser Clan k\u00e4mpft gerade schon.");
            return;
        }
        if (onlineCount(t) == 0) {
            err(p, "Aus diesem Clan ist niemand online.");
            return;
        }
        long secs = getConfig().getLong("fight-invite-seconds", 60);
        challenges.computeIfAbsent(t.key(), k -> new HashMap<>()).put(c.key(), System.currentTimeMillis() + secs * 1000L);
        tell(c, "&e" + p.getName() + " &7hat den Clan &6" + t.name + " &7zum Kampf herausgefordert.");
        for (UUID u : t.members.keySet()) {
            Player m = Bukkit.getPlayer(u);
            if (m == null || !t.isLead(u)) continue;
            TextComponent line = new TextComponent(prefix() + color("&c\u2694 &7Der Clan &6" + c.name + " &7fordert euch heraus! "));
            TextComponent yes = new TextComponent(color("&a&l[ANNEHMEN]"));
            yes.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/clan fight accept " + c.name));
            yes.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new Text("Kampf annehmen")));
            TextComponent no = new TextComponent(color(" &c&l[ABLEHNEN]"));
            no.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/clan fight deny " + c.name));
            no.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new Text("Kampf ablehnen")));
            line.addExtra(yes);
            line.addExtra(no);
            m.spigot().sendMessage(line);
            m.playSound(m.getLocation(), Sound.EVENT_RAID_HORN, 1f, 1f);
        }
    }

    private List<Clan> pendingChallengers(Clan target) {
        Map<String, Long> m = challenges.get(target.key());
        List<Clan> out = new ArrayList<>();
        if (m == null) return out;
        long now = System.currentTimeMillis();
        m.entrySet().removeIf(e -> e.getValue() < now || clans.get(e.getKey()) == null);
        for (String k : m.keySet()) out.add(clans.get(k));
        return out;
    }

    private Clan pickChallenger(Player p, Clan c, String[] a) {
        List<Clan> l = pendingChallengers(c);
        if (l.isEmpty()) {
            err(p, "Euer Clan hat keine offenen Herausforderungen.");
            return null;
        }
        if (a.length > 0) {
            for (Clan x : l) if (x.name.equalsIgnoreCase(a[0])) return x;
            err(p, "Von diesem Clan gibt es keine Herausforderung.");
            return null;
        }
        if (l.size() == 1) return l.get(0);
        err(p, "Es gibt mehrere Herausforderungen. Nutze &e/clan fight accept <Clan>&c.");
        return null;
    }

    private void fightAccept(Player p, Clan c, String[] a) {
        Clan other = pickChallenger(p, c, a);
        if (other == null) return;
        if (fights.containsKey(c.key()) || fights.containsKey(other.key())) {
            err(p, "Einer der Clans k\u00e4mpft schon.");
            return;
        }
        startFight(other, c);
    }

    private void fightDeny(Player p, Clan c, String[] a) {
        Clan other = pickChallenger(p, c, a);
        if (other == null) return;
        Map<String, Long> m = challenges.get(c.key());
        if (m != null) m.remove(other.key());
        tell(c, "Die Herausforderung von &e" + other.name + " &7wurde abgelehnt.");
        tell(other, "&e" + c.name + " &7hat euren Kampf abgelehnt.");
    }

    private void fightStop(Player p, Clan c) {
        Fight f = fights.get(c.key());
        if (f == null) {
            err(p, "Dein Clan k\u00e4mpft gerade nicht.");
            return;
        }
        endFight(f, f.a == c ? f.b : f.a, c.name + " hat aufgegeben");
    }

    private void startFight(Clan x, Clan y) {
        final Fight f = new Fight();
        f.a = x;
        f.b = y;
        f.total = Math.max(1, getConfig().getLong("fight-minutes", 10)) * 60_000L;
        long cd = Math.max(0, getConfig().getLong("fight-countdown-seconds", 10)) * 1000L;
        f.arena = arenaReady();
        f.startAt = System.currentTimeMillis() + (f.arena ? cd : 0L);
        f.end = f.startAt + f.total;
        f.bar = Bukkit.createBossBar("", BarColor.RED, BarStyle.SEGMENTED_10);
        fights.put(x.key(), f);
        fights.put(y.key(), f);
        Map<String, Long> m1 = challenges.get(x.key());
        if (m1 != null) m1.remove(y.key());
        Map<String, Long> m2 = challenges.get(y.key());
        if (m2 != null) m2.remove(x.key());
        updateBar(f);
        if (f.arena) {
            arena1.getWorld().setPVP(true);
            arena2.getWorld().setPVP(true);
            for (Clan c : new Clan[]{x, y}) {
                for (UUID u : c.members.keySet()) {
                    Player pl = Bukkit.getPlayer(u);
                    if (pl != null) enterArena(f, pl, c);
                }
            }
        } else {
            tell(x, "&7(Keine Arena eingerichtet, der Kampf l\u00e4uft ohne Teleport.)");
            tell(y, "&7(Keine Arena eingerichtet, der Kampf l\u00e4uft ohne Teleport.)");
        }
        Bukkit.broadcastMessage(prefix() + color("&c\u2694 &7Kampf: &6" + x.name + " &7gegen &6" + y.name + " &7- &f"
                + (f.total / 60000L) + " Minuten&7!"));
        for (Clan c : new Clan[]{x, y}) {
            for (UUID u : c.members.keySet()) {
                Player pl = Bukkit.getPlayer(u);
                if (pl != null) {
                    pl.sendTitle(color("&c&l\u2694 KAMPF \u2694"), color("&7" + x.name + " &8vs &7" + y.name), 5, 40, 10);
                    pl.playSound(pl.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 1f);
                }
            }
        }
        f.task = Bukkit.getScheduler().runTaskTimer(this, () -> {
            long now = System.currentTimeMillis();
            if (now < f.startAt) {
                long secs = (f.startAt - now + 999L) / 1000L;
                for (UUID u : f.part.keySet()) {
                    Player pl = Bukkit.getPlayer(u);
                    if (pl != null) pl.sendTitle(color("&e&l" + secs), color("&7Kampfbeginn!"), 0, 25, 0);
                }
                updateBar(f);
                return;
            }
            if (now >= f.end) {
                endFight(f, null, "Die Zeit ist um");
            } else {
                updateBar(f);
            }
        }, 20L, 20L);
    }

    private void updateBar(Fight f) {
        if (f.bar == null) return;
        long left = Math.max(0, f.end - System.currentTimeMillis());
        long s = left / 1000L;
        f.bar.setTitle(color("&c\u2694 &e" + f.a.name + " &f" + f.sa + " &8: &f" + f.sb + " &e" + f.b.name + " &8| &7"
                + String.format("%d:%02d", s / 60, s % 60)));
        f.bar.setProgress(Math.max(0.0, Math.min(1.0, left / (double) f.total)));
        for (Clan c : new Clan[]{f.a, f.b}) {
            for (UUID u : c.members.keySet()) {
                Player pl = Bukkit.getPlayer(u);
                if (pl != null) f.bar.addPlayer(pl);
            }
        }
    }

    /** @param forcedWinner null = nach Punkten entscheiden (Gleichstand = unentschieden) */
    private void endFight(Fight f, Clan forcedWinner, String reason) {
        if (f.task == null && f.bar == null) return;
        if (f.task != null) f.task.cancel();
        f.task = null;
        if (f.bar != null) f.bar.removeAll();
        f.bar = null;
        fights.remove(f.a.key());
        fights.remove(f.b.key());
        scheduleReturn(f);
        Clan winner = forcedWinner;
        if (winner == null) winner = f.sa > f.sb ? f.a : (f.sb > f.sa ? f.b : null);
        String score = "&8[&f" + f.sa + " &8: &f" + f.sb + "&8]";
        if (winner != null) {
            winner.wins++;
            save();
            Bukkit.broadcastMessage(prefix() + color("&c\u2694 &7" + reason + ". Der Clan &6" + winner.name + " &7gewinnt den Kampf gegen &6"
                    + (winner == f.a ? f.b.name : f.a.name) + " " + score + "&7!"));
        } else {
            Bukkit.broadcastMessage(prefix() + color("&c\u2694 &7" + reason + ". Der Kampf &6" + f.a.name + " &7gegen &6" + f.b.name
                    + " &7endet unentschieden " + score + "&7."));
        }
    }

    // ------------------------------------------------------------------
    // Arena
    // ------------------------------------------------------------------

    private boolean arenaReady() {
        return arena1 != null && arena1.getWorld() != null && arena2 != null && arena2.getWorld() != null;
    }

    private Fight fightOfPlayer(UUID u) {
        for (Fight f : fights.values()) if (f.part.containsKey(u)) return f;
        return null;
    }

    private void enterArena(Fight f, Player p, Clan c) {
        f.back.put(p.getUniqueId(), p.getLocation().clone());
        f.part.put(p.getUniqueId(), c);
        p.teleport(c == f.a ? arena1 : arena2);
        p.setFallDistance(0f);
        msg(p, "Du bist in der Arena! PvP ist an und du kannst den Loot besiegter Gegner einsammeln.");
    }

    private void fightJoin(Player p, Clan c) {
        Fight f = fights.get(c.key());
        UUID id = p.getUniqueId();
        if (f == null) {
            err(p, "Dein Clan k\u00e4mpft gerade nicht.");
            return;
        }
        if (!f.arena) {
            err(p, "Dieser Kampf l\u00e4uft ohne Arena.");
            return;
        }
        if (f.part.containsKey(id)) {
            err(p, "Du bist schon in der Arena.");
            return;
        }
        if (f.out.contains(id)) {
            err(p, "Du bist in diesem Kampf ausgeschieden.");
            return;
        }
        enterArena(f, p, c);
    }

    /** Nach dem Kampf: Ueberlebende werden nach einer Frist zurueckgeschickt, damit sie Loot einsammeln koennen. */
    private void scheduleReturn(Fight f) {
        if (!f.arena || f.part.isEmpty()) return;
        long secs = Math.max(0, getConfig().getLong("fight-return-seconds", 15));
        final List<UUID> ids = new ArrayList<>(f.part.keySet());
        for (UUID u : ids) {
            Location b = f.back.get(u);
            if (b != null) pendingReturn.put(u, b);
            Player pl = Bukkit.getPlayer(u);
            if (pl != null) msg(pl, "Du wirst in &e" + secs + " Sekunden &7zur\u00fcckteleportiert. Sammle jetzt den Loot ein!");
        }
        f.part.clear();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            for (UUID u : ids) {
                Location b = pendingReturn.remove(u);
                Player pl = Bukkit.getPlayer(u);
                if (pl != null && b != null && b.getWorld() != null) pl.teleport(b);
            }
        }, secs * 20L);
    }

    private void checkElimination(Fight f) {
        if (!f.arena || !fights.containsValue(f)) return;
        int na = 0;
        int nb = 0;
        for (Clan c : f.part.values()) {
            if (c == f.a) na++;
            else nb++;
        }
        if (na == 0 && nb == 0) endFight(f, null, "Alle sind ausgeschieden");
        else if (na == 0) endFight(f, f.b, f.a.name + " ist ausgeschieden");
        else if (nb == 0) endFight(f, f.a, f.b.name + " ist ausgeschieden");
    }

    private void arena(Player p, String[] a) {
        if (!p.hasPermission("clan.admin")) {
            err(p, "Daf\u00fcr fehlt dir die Berechtigung.");
            return;
        }
        if (a.length < 2) {
            msg(p, "Arena-Spawn 1: " + (arena1 == null ? "&cnicht gesetzt" : "&agesetzt")
                    + " &8| &7Spawn 2: " + (arena2 == null ? "&cnicht gesetzt" : "&agesetzt"));
            msg(p, "&e/clan arena set <1|2> &7und &e/clan arena tp <1|2>");
            return;
        }
        int idx = a[1].equals("1") ? 1 : (a[1].equals("2") ? 2 : 0);
        if (idx == 0) {
            err(p, "Nutze 1 oder 2.");
            return;
        }
        String sub = a[0].toLowerCase(Locale.ROOT);
        if (sub.equals("set")) {
            if (idx == 1) arena1 = p.getLocation().clone();
            else arena2 = p.getLocation().clone();
            save();
            msg(p, "Arena-Spawn &e" + idx + " &7gesetzt.");
        } else if (sub.equals("tp")) {
            Location l = idx == 1 ? arena1 : arena2;
            if (l == null) err(p, "Dieser Spawn ist nicht gesetzt.");
            else p.teleport(l);
        } else {
            err(p, "/clan arena set <1|2> oder /clan arena tp <1|2>");
        }
    }

    private void openFight(Player p) {
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null || !c.isLead(p.getUniqueId())) {
            openMenu(p);
            return;
        }
        Menu m = menu(6, "&c&lClan-Kampf");
        Fight f = fights.get(c.key());
        if (f != null) {
            long left = Math.max(0, (f.end - System.currentTimeMillis()) / 1000L);
            set(m, 22, item(Material.DIAMOND_SWORD, "&c\u2694 Kampf l\u00e4uft",
                    "&e" + f.a.name + " &f" + f.sa + " &8: &f" + f.sb + " &e" + f.b.name,
                    "&7noch " + String.format("%d:%02d", left / 60, left % 60)), null);
            set(m, 31, item(Material.RED_WOOL, "&cAufgeben", "&7Shift-Klick zum Best\u00e4tigen."), e -> {
                if (!e.isShiftClick()) return;
                later(p::closeInventory);
                later(() -> fightStop(p, c));
            });
        } else {
            int slot = 0;
            for (Clan ch : pendingChallengers(c)) {
                if (slot >= 9) break;
                final String name = ch.name;
                set(m, slot++, item(Material.LIME_BANNER, "&a" + ch.name + " &7fordert euch heraus", "", "&eKlicken zum Annehmen"), e -> {
                    fightAccept(p, c, new String[]{name});
                    later(p::closeInventory);
                });
            }
            slot = 9;
            for (Clan o : clans.values()) {
                if (slot >= 45) break;
                if (o == c) continue;
                final String name = o.name;
                set(m, slot++, item(Material.SHIELD, "&e" + o.name + " &8[&7" + o.tag + "&8]",
                        "&7Mitglieder: &f" + o.members.size() + " &8(&a" + onlineCount(o) + " online&8)",
                        "&7Kills: &f" + o.kills + " &8| &7Siege: &f" + o.wins, "", "&eKlicken zum Herausfordern"), e -> {
                    fightChallenge(p, c, name);
                    later(p::closeInventory);
                });
            }
        }
        set(m, 49, item(Material.ARROW, "&7Zur\u00fcck"), e -> later(() -> openMenu(p)));
        p.openInventory(m.inv);
    }

    // ------------------------------------------------------------------
    // Ereignisse
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        Player attacker = null;
        if (e.getDamager() instanceof Player a) attacker = a;
        else if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player a) attacker = a;
        if (attacker == null || attacker.equals(victim)) return;
        Clan ca = byPlayer.get(attacker.getUniqueId());
        Clan cv = byPlayer.get(victim.getUniqueId());
        if (ca != null && ca == cv && !ca.friendlyFire) {
            e.setCancelled(true);
            attacker.sendMessage(prefix() + ChatColor.RED + "Du darfst Clan-Mitglieder nicht schlagen. " + ChatColor.GRAY
                    + "(Friendly Fire ist aus)");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFightDamage(EntityDamageByEntityEvent e) {
        if (fights.isEmpty() || !(e.getEntity() instanceof Player victim)) return;
        Player attacker = null;
        if (e.getDamager() instanceof Player a) attacker = a;
        else if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player a) attacker = a;
        if (attacker == null || attacker.equals(victim)) return;
        Fight fa = fightOfPlayer(attacker.getUniqueId());
        if (fa == null || fa != fightOfPlayer(victim.getUniqueId())) return;
        if (fa.part.get(attacker.getUniqueId()) == fa.part.get(victim.getUniqueId())) return;
        if (System.currentTimeMillis() < fa.startAt) {
            e.setCancelled(true);
            return;
        }
        e.setCancelled(false);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFightCommand(PlayerCommandPreprocessEvent e) {
        if (fights.isEmpty() || !getConfig().getBoolean("fight-block-commands", true)) return;
        if (fightOfPlayer(e.getPlayer().getUniqueId()) == null || e.getPlayer().hasPermission("clan.admin")) return;
        String m = e.getMessage().toLowerCase(Locale.ROOT);
        if (m.startsWith("/clan fight") || m.startsWith("/clans fight") || m.equals("/cc") || m.startsWith("/cc ")) return;
        e.setCancelled(true);
        err(e.getPlayer(), "Im Kampf sind Befehle gesperrt (au\u00dfer /clan fight und /cc).");
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent e) {
        Location b = respawnBack.remove(e.getPlayer().getUniqueId());
        if (b != null && b.getWorld() != null) e.setRespawnLocation(b);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        UUID vid = e.getEntity().getUniqueId();
        Fight pf = fightOfPlayer(vid);
        if (pf != null) {
            Location b = pf.back.get(vid);
            if (b != null) respawnBack.put(vid, b);
            pf.part.remove(vid);
            pf.out.add(vid);
            if (e.getKeepInventory()) {
                for (org.bukkit.inventory.ItemStack it : e.getEntity().getInventory().getContents()) {
                    if (it != null && it.getType() != Material.AIR) e.getEntity().getWorld().dropItemNaturally(e.getEntity().getLocation(), it);
                }
                e.getEntity().getInventory().clear();
            }
            e.setKeepInventory(false);
            final Fight ff = pf;
            Bukkit.getScheduler().runTask(this, () -> checkElimination(ff));
        } else if (pendingReturn.containsKey(vid)) {
            respawnBack.put(vid, pendingReturn.remove(vid));
        }
        Player killer = e.getEntity().getKiller();
        if (killer == null) return;
        Clan ck = byPlayer.get(killer.getUniqueId());
        Clan cv = byPlayer.get(e.getEntity().getUniqueId());
        if (ck != null && ck != cv) {
            ck.kills++;
            save();
            Fight f = fights.get(ck.key());
            if (f != null && cv != null && fights.get(cv.key()) == f) {
                if (f.a == ck) f.sa++;
                else f.sb++;
                updateBar(f);
                String m = "&c\u2694 &e" + killer.getName() + " &7(" + ck.name + ") hat &e" + e.getEntity().getName()
                        + " &7(" + cv.name + ") besiegt! &8[&f" + f.sa + " &8: &f" + f.sb + "&8]";
                tell(f.a, m);
                tell(f.b, m);
            }
        }
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        if (warmups.isEmpty() || e.getTo() == null) return;
        if (e.getFrom().getBlockX() == e.getTo().getBlockX() && e.getFrom().getBlockY() == e.getTo().getBlockY()
                && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) return;
        BukkitTask t = warmups.remove(e.getPlayer().getUniqueId());
        if (t != null) {
            t.cancel();
            err(e.getPlayer(), "Teleport abgebrochen, du hast dich bewegt.");
        }
    }

    @EventHandler
    public void onChat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer();
        if (!chatToggle.contains(p.getUniqueId())) return;
        Clan c = byPlayer.get(p.getUniqueId());
        if (c == null) {
            chatToggle.remove(p.getUniqueId());
            return;
        }
        e.setCancelled(true);
        final String text = e.getMessage();
        Bukkit.getScheduler().runTask(this, () -> sendClanChat(p, c, text));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Clan c = byPlayer.get(e.getPlayer().getUniqueId());
        if (c == null) return;
        Fight jf = fights.get(c.key());
        if (jf != null && jf.bar != null) jf.bar.addPlayer(e.getPlayer());
        if (!c.motd.isEmpty()) msg(e.getPlayer(), "&6Clan-MOTD: &f" + c.motd);
        for (UUID u : c.members.keySet()) {
            Player m = Bukkit.getPlayer(u);
            if (m != null && !m.equals(e.getPlayer())) msg(m, "&a" + e.getPlayer().getName() + " &7ist online.");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        BukkitTask t = warmups.remove(id);
        if (t != null) t.cancel();
        Fight qf = fightOfPlayer(id);
        if (qf != null) {
            qf.part.remove(id);
            qf.out.add(id);
            Location qb = qf.back.get(id);
            if (qb != null && qb.getWorld() != null) e.getPlayer().teleport(qb);
            checkElimination(qf);
        }
        Location pr = pendingReturn.remove(id);
        if (pr != null && pr.getWorld() != null) e.getPlayer().teleport(pr);
        Clan c = byPlayer.get(id);
        if (c == null) return;
        hideBar(c, e.getPlayer());
        for (UUID u : c.members.keySet()) {
            Player m = Bukkit.getPlayer(u);
            if (m != null && !m.equals(e.getPlayer())) msg(m, "&c" + e.getPlayer().getName() + " &7ist offline.");
        }
    }

    // ------------------------------------------------------------------
    // Tab-Completion
    // ------------------------------------------------------------------

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (cmd.getName().equalsIgnoreCase("cc")) return Collections.emptyList();
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(SUBS);
            if (sender.hasPermission("clan.admin")) {
                subs.add("forcedisband");
                subs.add("arena");
            }
            return filter(subs, args[0]);
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            Clan mine = sender instanceof Player p ? byPlayer.get(p.getUniqueId()) : null;
            switch (sub) {
                case "invite" -> {
                    List<String> names = new ArrayList<>();
                    for (Player o : Bukkit.getOnlinePlayers()) {
                        if (!byPlayer.containsKey(o.getUniqueId())) names.add(o.getName());
                    }
                    return filter(names, args[1]);
                }
                case "kick", "promote", "demote", "transfer" -> {
                    List<String> names = new ArrayList<>();
                    if (mine != null) for (UUID u : mine.members.keySet()) names.add(nameOf(u));
                    return filter(names, args[1]);
                }
                case "info", "members", "join", "forcedisband" -> {
                    return filter(clanNames(), args[1]);
                }
                case "accept", "deny" -> {
                    List<String> names = new ArrayList<>();
                    if (sender instanceof Player p) for (Clan c : validInvites(p.getUniqueId())) names.add(c.name);
                    return filter(names, args[1]);
                }
                case "disband" -> {
                    return filter(Collections.singletonList("confirm"), args[1]);
                }
                case "arena" -> {
                    return filter(Arrays.asList("set", "tp"), args[1]);
                }
                case "fight", "war" -> {
                    List<String> opts = new ArrayList<>(Arrays.asList("accept", "deny", "stop", "status", "join"));
                    opts.addAll(clanNames());
                    return filter(opts, args[1]);
                }
                default -> {
                    return Collections.emptyList();
                }
            }
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("arena")) return filter(Arrays.asList("1", "2"), args[2]);
        if (args.length == 3 && args[0].equalsIgnoreCase("transfer")) return filter(Collections.singletonList("confirm"), args[2]);
        return Collections.emptyList();
    }

    private List<String> clanNames() {
        List<String> l = new ArrayList<>();
        for (Clan c : clans.values()) l.add(c.name);
        return l;
    }

    private static List<String> filter(List<String> in, String start) {
        String s = start.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String x : in) if (x.toLowerCase(Locale.ROOT).startsWith(s)) out.add(x);
        return out;
    }
}
