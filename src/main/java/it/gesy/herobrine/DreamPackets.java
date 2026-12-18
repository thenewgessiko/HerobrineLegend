package it.gesy.herobrine;

import com.github.retrooper.packetevents.event.*;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientTeleportConfirm;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Packet thread only touches the clock, never Bukkit. */
final class DreamPackets extends PacketListenerAbstract {
    final Map<UUID,DreamClock> pending=new ConcurrentHashMap<>();
    DreamPackets(){super(PacketListenerPriority.MONITOR);}
    @Override public void onPacketSend(PacketSendEvent e){
        if(e.isCancelled() || e.getPacketType()!=PacketType.Play.Server.PLAYER_POSITION_AND_LOOK) return;
        UUID id=e.getUser().getUUID();
        var clock=id==null?null:pending.get(id);
        if(clock!=null) clock.sent(new WrapperPlayServerPlayerPositionAndLook(e).getTeleportId());
    }
    @Override public void onPacketReceive(PacketReceiveEvent e){
        if(e.isCancelled() || pending.isEmpty())return;
        var type=e.getPacketType();
        boolean rotation=type==PacketType.Play.Client.PLAYER_ROTATION || type==PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION;
        if(!rotation && type!=PacketType.Play.Client.PLAYER_LOADED && type!=PacketType.Play.Client.TELEPORT_CONFIRM)return;
        UUID id=e.getUser().getUUID();
        var clock=id==null?null:pending.get(id);
        if(clock==null)return;
        if(type!=PacketType.Play.Client.TELEPORT_CONFIRM)clock.ready(System.nanoTime(),rotation);
        else clock.accepted(new WrapperPlayClientTeleportConfirm(e).getTeleportId(),System.nanoTime());
    }
}
