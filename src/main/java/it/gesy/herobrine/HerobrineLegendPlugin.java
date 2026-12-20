package it.gesy.herobrine;

import com.github.retrooper.packetevents.PacketEvents;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.bukkit.plugin.java.JavaPlugin;

public final class HerobrineLegendPlugin extends JavaPlugin implements TabCompleter {
    // Keep command suggestions in one registry, reused by the completer.
    private static final List<String> SUBCOMMANDS = Collections.unmodifiableList(Arrays.asList(
            "status", "jumpscare", "attack", "fear", "setfear", "reload"));
    private static final List<String> PLAYER_ARGUMENT_COMMANDS = Collections.unmodifiableList(Arrays.asList(
            "jumpscare", "attack", "fear", "setfear"));
    private static final List<String> FEAR_VALUES = Collections.unmodifiableList(Arrays.asList(
            "0", "5", "25", "30", "40", "50", "65", "70", "75", "80", "85", "90", "95", "100", "110", "115", "120", "125", "130", "135", "140", "145", "170", "190", "195", "199", "200"));
    private Nightmares nightmares;
    boolean dreaming(Player p){return nightmares!=null && nightmares.contains(p);}
    boolean encounterWorld(org.bukkit.World w,org.bukkit.World anchor){
        if(w==null || anchor==null)return false;
        boolean privateWorld=(nightmares!=null && nightmares.isLimbo(w))
                || w.getName().equalsIgnoreCase(getConfig().getString(DreamClock.L+"world-name","herobrine_limbo"));
        boolean excluded=getConfig().getStringList(EncounterWorlds.LIST).stream().anyMatch(w.getName()::equalsIgnoreCase);
        return EncounterWorlds.allowed(w==anchor,w.getEnvironment(),privateWorld,excluded);
    }
    private RitualManager ritualManager;
    private HorrorManager horrorManager;
    private EncounterState encounterState;
    private HerobrineController herobrineController;

    public HorrorManager getHorrorManager() { return horrorManager; }

    private void installMirrorDefaults() {
        var path = getDataFolder().toPath().resolve("config.yml");
        try {
            var current = new org.bukkit.configuration.file.YamlConfiguration();
            current.load(path.toFile());
            boolean changed=MirrorReplay.migrate(current);
            changed |= FearRoadmap.upgrade(current);
            changed |= Possession.install(current);
            changed |= Impostor.install(current);
            changed |= DreamClock.install(current);
            changed |= EncounterWorlds.install(current);
            if (!current.contains(PacketAvatar.ENABLED)) {
                current.set(PacketAvatar.ENABLED,true);
                changed=true;
            }
            if (changed) {
                current.save(path.toFile());
                reloadConfig();
            }
            if (current.contains("doppelganger") && current.contains("skin-corruption")) return;
            try (var stream = getResource("config.yml")) {
                if (stream == null) return;
                String bundled = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                int start = bundled.indexOf("# A private alternative");
                int eyes = bundled.indexOf("# Eye rectangles");
                if (start < 0 || eyes <= start) return;
                String additions = "";
                if (!current.contains("doppelganger")) additions += bundled.substring(start,eyes);
                if (!current.contains("skin-corruption")) {
                    int oldRow = current.getInt("doppelganger.eye-row",4);
                    additions += bundled.substring(eyes).replace("eye-row: 4","eye-row: "+oldRow);
                }
                java.nio.file.Files.writeString(path, "\n"+additions,
                        java.nio.file.StandardOpenOption.APPEND);
                reloadConfig();
            }
        } catch (Exception ex) {
            getLogger().warning("Could not add Doppelganger defaults: "+ex.getMessage());
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        installMirrorDefaults();
        if (getServer().getPluginManager().getPlugin("packetevents") == null) {
            getLogger().severe("PacketEvents not found. HerobrineLegend requires PacketEvents 2.14.0 or later.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (!PacketEvents.getAPI().isInitialized()) {
            getLogger().severe("PacketEvents is not initialized. Check your PacketEvents installation.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        getCommand("herobrine").setTabCompleter(this);

        encounterState = new EncounterState(this);
        encounterState.load();
        herobrineController = new HerobrineController(this, encounterState);
        ritualManager = new RitualManager(this, encounterState, herobrineController);
        horrorManager = new HorrorManager(this, encounterState);
        herobrineController.setHorrorManager(horrorManager);
        getServer().getPluginManager().registerEvents(ritualManager, this);
        getServer().getPluginManager().registerEvents(herobrineController, this);
        nightmares=new Nightmares(this,encounterState,herobrineController);
        nightmares.start();
        herobrineController.start();
        horrorManager.start();

        getLogger().info("HerobrineLegend 0.4.5-dev25 enabled with PacketEvents.");
        if (encounterState.isActive()) {
            getLogger().info("Herobrine is already summoned: the encounter system has been restored.");
        }
    }

    @Override
    public void onDisable() {
        if(nightmares!=null) nightmares.close();
        if (horrorManager != null) horrorManager.shutdown();
        if (herobrineController != null) herobrineController.shutdown();
        if (encounterState != null) encounterState.save();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("herobrine")) return false;
        if (!sender.hasPermission("herobrinelegend.admin")) {
            sender.sendMessage(ChatColor.RED + "You do not have permission.");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("status")) {
            sender.sendMessage(ChatColor.GOLD + "HerobrineLegend: "
                    + (encounterState.isActive() ? ChatColor.GREEN + "SUMMONED" : ChatColor.GRAY + "INACTIVE"));
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            nightmares.stopAll();
            reloadConfig();
            nightmares.refreshSky();
            herobrineController.refreshConfiguration();
            horrorManager.refreshConfiguration();
            sender.sendMessage(ChatColor.GREEN + "Configuration reloaded.");
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("jumpscare")) {
            if (!encounterState.isActive()) {
                sender.sendMessage(ChatColor.RED + "Herobrine is not summoned. Activate the altar first.");
                return true;
            }
            org.bukkit.entity.Player player = getServer().getPlayerExact(args[1]);
            if (player == null) { sender.sendMessage(ChatColor.RED + "Player is not online."); return true; }
            sender.sendMessage(herobrineController.forceJumpscare(player)
                    ? ChatColor.GREEN + "Forced appearance near " + player.getName()
                    : ChatColor.RED + "Unable to spawn Herobrine near the player.");
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("attack")) {
            if (!encounterState.isActive()) {
                sender.sendMessage(ChatColor.RED + "Herobrine is not summoned. Activate the altar first.");
                return true;
            }
            org.bukkit.entity.Player player = getServer().getPlayerExact(args[1]);
            if (player == null) {
                sender.sendMessage(ChatColor.RED + "Player is not online.");
                return true;
            }
            if (herobrineController.forceAttack(player)) {
                sender.sendMessage(ChatColor.GREEN + "Forced Herobrine attack on " + player.getName() + " started (5 seconds).");
            } else {
                sender.sendMessage(ChatColor.RED + "Unable to spawn Herobrine near " + player.getName() + ". Check available space and the skin.");
            }
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("fear")) {
            org.bukkit.entity.Player player = getServer().getPlayerExact(args[1]);
            if (player == null) { sender.sendMessage(ChatColor.RED + "Player is not online."); return true; }
            sender.sendMessage(ChatColor.GOLD + player.getName() + ": Fear " + horrorManager.getFear(player) + "/" + FearRoadmap.maximum(getConfig()));
            return true;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("setfear")) {
            org.bukkit.entity.Player player = getServer().getPlayerExact(args[1]);
            if (player == null) { sender.sendMessage(ChatColor.RED + "Player is not online."); return true; }
            try {
                int amount = Integer.parseInt(args[2]);
                horrorManager.setFear(player, amount);
                sender.sendMessage(ChatColor.GREEN + "Fear for " + player.getName() + " set to " + horrorManager.getFear(player));
            } catch (NumberFormatException e) { sender.sendMessage(ChatColor.RED + "Enter a whole number."); }
            return true;
        }
        sender.sendMessage(ChatColor.YELLOW + "/herobrine status | jumpscare <player> | attack <player> | fear <player> | setfear <player> <amount> | reload");
        return true;
    }
    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!command.getName().equalsIgnoreCase("herobrine")
                || !sender.hasPermission("herobrinelegend.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) return matching(SUBCOMMANDS, args[0]);
        if (args.length == 2 && PLAYER_ARGUMENT_COMMANDS.contains(args[0].toLowerCase(Locale.ROOT))) {
            List<String> names = new ArrayList<>();
            for (Player player : getServer().getOnlinePlayers()) {
                if (sender instanceof Player && !((Player) sender).canSee(player)) continue;
                names.add(player.getName());
            }
            return matching(names, args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("setfear")) {
            return matching(FEAR_VALUES, args[2]);
        }
        return Collections.emptyList();
    }

    private static List<String> matching(List<String> values, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        for (String value : values) {
            if (value.toLowerCase(Locale.ROOT).startsWith(lower)) matches.add(value);
        }
        return matches;
    }

}
