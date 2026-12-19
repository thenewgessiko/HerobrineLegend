package it.gesy.herobrine;

import org.bukkit.event.block.Action;

final class LimboControls {
    private static boolean control(String type){
        return type.endsWith("_DOOR") || type.endsWith("_TRAPDOOR") || type.endsWith("_FENCE_GATE")
                || type.endsWith("_BUTTON") || type.equals("LEVER");
    }
    static boolean permitted(String type,Action action){
        return switch(action){
            case PHYSICAL -> type.endsWith("_PRESSURE_PLATE") || type.equals("TRIPWIRE");
            case RIGHT_CLICK_BLOCK -> control(type) && !type.equals("IRON_DOOR") && !type.equals("IRON_TRAPDOOR");
            default -> false;
        };
    }
    static boolean circuit(String type){
        return control(type) || permitted(type,Action.PHYSICAL) || switch(type){
            case "TRIPWIRE_HOOK","REDSTONE_WIRE","REPEATER","COMPARATOR","REDSTONE_TORCH",
                 "REDSTONE_WALL_TORCH","REDSTONE_LAMP","OBSERVER" -> true;
            default -> type.endsWith("COPPER_BULB");
        };
    }
}
