package it.gesy.herobrine;

import org.bukkit.configuration.ConfigurationSection;

/** Immutable decision made before the appearance awards Fear. */
record FearRoadmap(int start, boolean hunting, boolean mirror, boolean aggressive) {
    static FearRoadmap choose(int fear, boolean hunting, ConfigurationSection config) {
        boolean attack = hunting;
        boolean mirror = !attack && MirrorReplay.selected(fear,config);
        String key = "herobrine.stalking.eye-jumpscare.";
        boolean aggressive = !attack && fear >= config.getInt(key+"min-fear",65)
                && fear <= config.getInt(key+"max-fear",99);
        return new FearRoadmap(fear,attack,mirror,aggressive);
    }
}
