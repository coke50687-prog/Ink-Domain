package ink.domain;

import java.util.*;
import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

public final class Sync {
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        new ResourceLocation(InkDomain.ID,"paint"), () -> "6", "6"::equals, "6"::equals);
    // Only installed on the physical client. No client classes in the server linkage.
    public static Consumer<Frame> receive = frame -> {};
    public record Hit(Vec3 pos,int entity,int kind) {}
    public record Reed(Vec3 root,int born,int kind) {}
    public record Frame(UUID id,UUID owner, ResourceLocation dimension, Vec3 center, int age, int closing,
                        List<Flight> flights, List<Hit> hits,List<Reed> reeds) {}

    public static Consumer<Stroke> stroke=s->{};
    private record Swing(){}
    public static void request(){CHANNEL.sendToServer(new Swing());}
    static void show(Stroke s,ServerLevel level){
        Vec3 p=s.origin();
        CHANNEL.send(PacketDistributor.NEAR.with(()->new PacketDistributor.TargetPoint(p.x,p.y,p.z,80,level.dimension())),s);
    }
    static void init() {
        CHANNEL.messageBuilder(Swing.class,1,NetworkDirection.PLAY_TO_SERVER)
            .encoder((s,b)->{}).decoder(b->new Swing())
            .consumerMainThread((s,c)->{Stroke.attack(c.get().getSender());c.get().setPacketHandled(true);}).add();
        CHANNEL.messageBuilder(Stroke.class,2,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((s,b)->{
                b.writeUUID(s.caster());b.writeResourceLocation(s.dim());
                put(b,s.origin());put(b,s.aim());put(b,s.axis());b.writeByte(s.step()).writeByte(s.stacks());
            }).decoder(b->new Stroke(b.readUUID(),b.readResourceLocation(),get(b),get(b),get(b),b.readByte(),b.readByte()))
            .consumerMainThread((s,c)->{stroke.accept(s);c.get().setPacketHandled(true);}).add();
        CHANNEL.messageBuilder(Frame.class,0,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Sync::encode).decoder(Sync::decode)
            .consumerMainThread((frame,ctx) -> { receive.accept(frame); ctx.get().setPacketHandled(true); })
            .add();
    }

    static void broadcast(ServerLevel world, Frame frame) {
        Vec3 p = frame.center();
        CHANNEL.send(PacketDistributor.NEAR.with(() ->
            new PacketDistributor.TargetPoint(p.x,p.y,p.z,80,world.dimension())), frame);
    }

    static void put(FriendlyByteBuf b, Vec3 p) {
        b.writeDouble(p.x).writeDouble(p.y).writeDouble(p.z);
    }
    static Vec3 get(FriendlyByteBuf b) {
        return new Vec3(b.readDouble(),b.readDouble(),b.readDouble());
    }
    static void encode(Frame f, FriendlyByteBuf b) {
        b.writeUUID(f.id); b.writeUUID(f.owner);
        b.writeResourceLocation(f.dimension);
        put(b,f.center);
        b.writeInt(f.age).writeInt(f.closing);
        b.writeVarInt(f.flights.size());
        for (Flight a : f.flights) {
            b.writeBoolean(a.dragon()).writeInt(a.start());
            put(b,a.from()); put(b,a.control()); put(b,a.target());
        }
        b.writeVarInt(f.hits.size());
        for (Hit h:f.hits){put(b,h.pos); b.writeVarInt(h.entity); b.writeByte(h.kind);}
        b.writeVarInt(f.reeds.size());
        for (Reed r:f.reeds) {
            b.writeFloat((float)r.root.x).writeFloat((float)r.root.y).writeFloat((float)r.root.z);
            b.writeShort(r.born).writeByte(r.kind);
        }
    }
    static Frame decode(FriendlyByteBuf b) {
        UUID id = b.readUUID(), owner=b.readUUID();
        var dim = b.readResourceLocation();
        Vec3 center = get(b);
        int age = b.readInt(), closing = b.readInt();
        List<Flight> paths = new ArrayList<>();
        for (int n=b.readVarInt(); n>0; n--)
            paths.add(new Flight(b.readBoolean(),b.readInt(),get(b),get(b),get(b)));
        List<Hit> hits = new ArrayList<>();
        for (int n=b.readVarInt(); n>0; n--) hits.add(new Hit(get(b),b.readVarInt(),b.readByte()));
        List<Reed> reeds=new ArrayList<>();
        for(int n=b.readVarInt();n>0;n--)
            reeds.add(new Reed(new Vec3(b.readFloat(),b.readFloat(),b.readFloat()),b.readUnsignedShort(),b.readUnsignedByte()));
        return new Frame(id,owner,dim,center,age,closing,paths,hits,reeds);
    }
}
