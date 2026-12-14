package ink.domain;

import java.util.*;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=InkDomain.ID)
public final class DomainManager {
    public static final double R = 20;
    public static final int LIFE = 800, FADE = 20;
    private static final Map<UUID,Domain> active = new HashMap<>();
    private static final List<Domain> fading = new ArrayList<>();

    static boolean bound(Entity player, ItemStack fan) {
        Domain d = active.get(player.getUUID());
        return d != null && d.matches(fan);
    }
    static void clear(ItemStack fan) {
        fan.removeTagKey("DomainActive");
        fan.removeTagKey("InkDomainId");
    }
    static void toggle(ServerPlayer player, ItemStack fan) {
        if (active.containsKey(player.getUUID())) {
            stop(player);
            return;
        }
        Domain d = new Domain(player,fan);
        active.put(player.getUUID(),d);
        fan.getOrCreateTag().putBoolean("DomainActive",true);
        fan.getOrCreateTag().putUUID("InkDomainId",d.id);
        player.getCooldowns().addCooldown(fan.getItem(),8);
        d.sound(SoundEvents.BOOK_PAGE_TURN,1.35f);
        d.sound(SoundEvents.AMETHYST_BLOCK_CHIME,1.7f);
        d.send();
    }

    static void stop(ServerPlayer p) {
        Domain d = active.remove(p.getUUID());
        if (d == null) return;
        d.closing = d.age;
        fading.add(d);
        for (int i=0;i<p.getInventory().getContainerSize();i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (d.matches(s)) clear(s);
        }
        if (d.matches(d.fan)) clear(d.fan);
        p.getCooldowns().addCooldown(InkDomain.FAN.get(),FADE);
        d.sound(SoundEvents.BOOK_PAGE_TURN,.7f);
        d.send();
    }
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.LOWEST) public static void death(LivingDeathEvent e) {
        LivingEntity t=e.getEntity();
        if(t instanceof ServerPlayer p) {stop(p);return;}
        if(!(e.getSource().getEntity() instanceof ServerPlayer killer)) return;
        Domain d=active.get(killer.getUUID());
        if(d!=null && d.eligible(t)) d.pending.putIfAbsent(t.getUUID(),t);
    }
    @SubscribeEvent public static void left(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {stop(p);Stroke.forget(p.getUUID());}
    }
    @SubscribeEvent public static void moved(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {stop(p);Stroke.forget(p.getUUID());}
    }
    @SubscribeEvent public static void shutdown(ServerStoppedEvent e) {
        active.clear(); fading.clear(); Stroke.clear();
    }
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent e) {
        if(e.phase!=TickEvent.Phase.END)return;
        Stroke.tick();
        if(active.isEmpty() && fading.isEmpty())return;
        fading.removeIf(d -> {
            d.age++;
            if ((d.age-d.closing)%5==0) d.send();
            return d.age-d.closing >= FADE;
        });
        for (Domain d : List.copyOf(active.values())) {
            if (d.closing>=0) continue;
            if (++d.age>=LIFE || !d.valid()) stop(d.owner);
            else d.tick();
        }
    }

    static int layers(ServerPlayer p){
        Domain d=active.get(p.getUUID());
        return d==null?-1:Math.min(10,d.reeds.size());
    }
    static void mark(ServerPlayer p,LivingEntity t,boolean heavy){
        Domain d=active.get(p.getUUID());
        if(d==null || !d.eligible(t))return;
        d.hits.add(new Sync.Hit(t.getBoundingBox().getCenter().subtract(d.c),t.getId(),heavy?2:1));
        if(t.isAlive())d.marked=t;
    }
    private record Attack(Flight path, LivingEntity victim) {}
    private static final class Domain {
        final UUID id = UUID.randomUUID();
        final ServerPlayer owner;
        final ServerLevel world;
        final Vec3 c;
        ItemStack fan;
        LivingEntity marked;
        int age, closing=-1, nextDragon=55;
        final List<Attack> attacks = new ArrayList<>();
        final Map<UUID,LivingEntity> pending=new LinkedHashMap<>();
        final List<Sync.Reed> reeds=new ArrayList<>();
        final List<Sync.Hit> hits = new ArrayList<>();
        Domain(ServerPlayer p, ItemStack s) {
            owner=p; world=p.serverLevel(); c=p.position(); fan=s;
        }
        boolean matches(ItemStack s) {
            return s.is(InkDomain.FAN.get()) && InkFanItem.open(s)
                && s.getTag().hasUUID("InkDomainId") && id.equals(s.getTag().getUUID("InkDomainId"));
        }
        boolean valid() {
            if (!owner.isAlive() || owner.isRemoved() || owner.level()!=world
                || owner.position().distanceTo(c)>R+10) return false;
            for (int i=0;i<owner.getInventory().getContainerSize();i++) {
                ItemStack s=owner.getInventory().getItem(i);
                if (matches(s)) { fan=s; return true; }
            }
            return false;
        }
        void sound(SoundEvent event,float pitch) {
            world.playSound(null,c.x,c.y,c.z,event,SoundSource.PLAYERS,.85f,pitch);
        }
        void send() {
            Sync.broadcast(world,new Sync.Frame(id,owner.getUUID(),world.dimension().location(),c,age,closing,
                attacks.stream().map(Attack::path).toList(),List.copyOf(hits),List.copyOf(reeds)));
            hits.clear();
        }
        boolean hostile(LivingEntity t) {return t.isAlive() && eligible(t);}
        boolean eligible(LivingEntity t) {
            return t instanceof Enemy && !(t instanceof Player) && t!=owner
                && !t.isRemoved() && t.level()==world && !t.isSpectator()
                && !owner.isAlliedTo(t) && !(t instanceof TamableAnimal pet && pet.isTame())
                && t.position().distanceToSqr(c)<=R*R;
        }
        void launch(boolean dragon,LivingEntity t) {
            double a = world.random.nextDouble()*Math.PI*2;
            Vec3 from = dragon ? Flight.orbit(age) : new Vec3(13*Math.cos(a),8,13*Math.sin(a));
            Vec3 target = t.getBoundingBox().getCenter().subtract(c);
            Vec3 mid = from.lerp(target,.5).add(2*Math.sin(a),dragon?5:3,-2*Math.cos(a));
            attacks.add(new Attack(new Flight(dragon,age,from,mid,target),t));
        }
        final Map<UUID,Integer> touchAfter=new HashMap<>();
        List<LivingEntity> nearby=List.of();
        double attack(){return owner.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE);}
        void contact() {
            if(age%4==0) {
                nearby=world.getEntitiesOfClass(LivingEntity.class,new AABB(c,c).inflate(R),this::hostile);
                touchAfter.values().removeIf(until->until<=age);
            }
            if(nearby.isEmpty()) return;
            var paths=attacks.stream().map(Attack::path).filter(Flight::dragon).toList();
            double growth=0;
            for(Sync.Reed reed:reeds) {
                double x=Math.min(1,(age-reed.born())/18.0);
                growth+=x*x*(3-2*x);
            }
            Vec3 head=Flight.spine(paths,age);
            Vec3 forward=head.subtract(Flight.spine(paths,age-.35)).normalize();
            Vec3 side=forward.cross(new Vec3(0,1,0)).normalize();
            int n=(int)Math.ceil(Flight.span(growth)*2);
            Vec3[] line=new Vec3[n+2];
            line[0]=head.add(forward.scale(.76));
            for(int i=0;i<=n;i++) line[i+1]=Flight.body(paths,age,growth,side,(double)i/n);
            for(LivingEntity mob:nearby) {
                if(!hostile(mob) || touchAfter.getOrDefault(mob.getUUID(),0)>age) continue;
                boolean locked=false;
                for(Attack a:attacks) if(a.victim==mob && a.path.dragon() && age<=a.path.start()+a.path.dive()) locked=true;
                if(locked) continue;
                AABB box=mob.getBoundingBox().move(-c.x,-c.y,-c.z);
                if(Flight.intersects(box,line)) {
                    if(mob.hurt(world.damageSources().indirectMagic(owner,owner),Flight.graze(reeds.size(),attack()))) {
                        touchAfter.put(mob.getUUID(),age+Flight.CONTACT_DELAY);
                        hits.add(new Sync.Hit(mob.getBoundingBox().getCenter().subtract(c),mob.getId(),1));
                    }
                }
            }
        }
        void tick() {
            attacks.removeIf(a -> age-a.path.start()>a.path.duration()+(a.path.dragon()?25:2));
            boolean dirty=false;
            for(LivingEntity dead:pending.values()) {
                if(!dead.isDeadOrDying()) continue;
                int kind=dead.getMaxHealth()>=150?3:dead.getMaxHealth()>=40?2:1;
                if(reeds.size()==20) reeds.remove(0);
                reeds.add(new Sync.Reed(dead.position().subtract(c),age,kind));
                dirty=true;
                if(reeds.size()==10) sound(SoundEvents.AMETHYST_BLOCK_CHIME,.68f);
            }
            pending.clear();
            if (age%11==0) {
                var targets=world.getEntitiesOfClass(LivingEntity.class,new AABB(c,c).inflate(R),this::hostile);
                if (!targets.isEmpty()) {
                    int i=world.random.nextInt(targets.size());
                    launch(false,targets.get(i));
                    dirty=true;
                    if (age>=nextDragon) {
                        launch(true,marked!=null && hostile(marked)?marked:targets.get((i+1)%targets.size()));
                        marked=null;
                        nextDragon=age+55;
                    }
                }
            }
            for (Attack a : attacks) {
                Flight f=a.path;
                if (age-f.start()!=f.dive()) continue;
                LivingEntity t=a.victim;
                if (!hostile(t) || !t.getBoundingBox().inflate(f.dragon()?2:1.25).contains(c.add(f.target()))) continue;
                if (t.hurt(world.damageSources().indirectMagic(owner,owner),Flight.strike(f.dragon(),reeds.size(),
                        owner.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)))) {
                    if (f.dragon()) t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,40,1),owner);
                    if(f.dragon()) touchAfter.put(t.getUUID(),age+Flight.CONTACT_DELAY);
                    hits.add(new Sync.Hit(t.getBoundingBox().getCenter().subtract(c),t.getId(),f.dragon()?2:0));
                }
            }
            contact();
            if (dirty || !hits.isEmpty() || age%5==0) send();
        }
    }
}
