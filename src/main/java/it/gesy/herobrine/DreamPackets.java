package it.gesy.herobrine;

import com.github.retrooper.packetevents.event.*;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientTeleportConfirm;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientEntityAction;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Packet thread only touches concurrent session data, never Bukkit. */
final class DreamPackets extends PacketListenerAbstract {
    final Map<UUID,DreamClock> pending=new ConcurrentHashMap<>();
    final Set<UUID> paralysis=ConcurrentHashMap.newKeySet();
    DreamPackets(){super(PacketListenerPriority.HIGHEST);}
    boolean blocked(UUID id,WrapperPlayClientEntityAction.Action action){
        return id!=null && action==WrapperPlayClientEntityAction.Action.LEAVE_BED && paralysis.contains(id);
    }
    @Override public void onPacketSend(PacketSendEvent e){
        if(e.isCancelled() || e.getPacketType()!=PacketType.Play.Server.PLAYER_POSITION_AND_LOOK) return;
        UUID id=e.getUser().getUUID();
        var clock=id==null?null:pending.get(id);
        if(clock!=null) clock.sent(new WrapperPlayServerPlayerPositionAndLook(e).getTeleportId());
    }
    @Override public void onPacketReceive(PacketReceiveEvent e){
        if(e.isCancelled())return;
        var type=e.getPacketType();
        if(type==PacketType.Play.Client.ENTITY_ACTION && !paralysis.isEmpty()){
            UUID player=e.getUser().getUUID();
            if(player!=null && paralysis.contains(player) && blocked(player,new WrapperPlayClientEntityAction(e).getAction()))
                e.setCancelled(true);
            return;
        }
        if(pending.isEmpty())return;
        boolean rotation=type==PacketType.Play.Client.PLAYER_ROTATION || type==PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION;
        if(!rotation && type!=PacketType.Play.Client.PLAYER_LOADED && type!=PacketType.Play.Client.TELEPORT_CONFIRM)return;
        UUID id=e.getUser().getUUID();
        var clock=id==null?null:pending.get(id);
        if(clock==null)return;
        if(type!=PacketType.Play.Client.TELEPORT_CONFIRM)clock.ready(System.nanoTime(),rotation);
        else clock.accepted(new WrapperPlayClientTeleportConfirm(e).getTeleportId(),System.nanoTime());
    }
}
