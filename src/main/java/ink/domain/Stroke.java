package ink.domain;

import java.util.*;
import net.minecraft.world.phys.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.sounds.*;
import static java.lang.Math.*;

public record Stroke(UUID caster,net.minecraft.resources.ResourceLocation dim,Vec3 origin,Vec3 aim,Vec3 axis,int step,int stacks) {
    public boolean wave(){return step==3;}
    public boolean wyrm(){return step==3 && stacks>=10;}
    public int duration(){return stacks<0?(wave()?15:6):(wave()?19:8);}
    public double width(){return (step==2?1.65:1.14)*(1+.035*max(0,stacks));}
    public boolean sweep(){return stacks>=0 && step<3;}
    public boolean serpent(){return stacks>=0 && step==3;}
    public double radius(){return (step==2?5.8:5.0)+stacks*.12;}
    public double angle(){return step==2?1.39:1.10;}
    public Vec3 horizontal(){
        Vec3 right=aim.cross(new Vec3(0,1,0)).normalize();
        if(right.lengthSqr()<.5) right=axis.subtract(aim.scale(axis.dot(aim))).normalize();
        return right;
    }
    public Vec3 arc(double t,double elevation){
        Vec3 right=horizontal(),up=right.cross(aim).normalize();
        double a=t*angle();
        Vec3 dir=aim.scale(cos(a)).add(right.scale(sin(a)));
        return dir.scale(cos(elevation)*radius()).add(up.scale(sin(elevation)*radius()));
    }
    public Vec3 snake(double tick){
        double z=min(14.4,max(0,tick)*.9);
        double offset=1.35*sin(z*PI/4.8)*min(1,z/2.4);
        return aim.scale(z).add(aim.cross(axis).normalize().scale(offset));
    }
    public Vec3 point(double age,double t){
        if(serpent())return snake(age);
        if(sweep())return arc(t,step==2?.015*cos(PI*t):.205*t);
        double a=t*(step==2?1.35:1.05);
        double front=1.92+1.04*cos(a)+max(0,age-3)*(wave()?.91:0);
        return aim.scale(front).add(axis.scale(sin(a)*width()*1.42));
    }
    private record Combo(long next,int step){}
    private static final Map<UUID,Combo> combos=new HashMap<>();
    private static final List<Cast> casts=new ArrayList<>();
    static void clear(){casts.clear(); combos.clear();}
    static void forget(UUID id){combos.remove(id);casts.removeIf(c->c.p.getUUID().equals(id));}
    static void attack(ServerPlayer p){
        if(p==null || !p.isAlive() || p.isSpectator() || p.isUsingItem() ||
           !p.getMainHandItem().is(InkDomain.FAN.get())) return;
        long now=p.serverLevel().getGameTime();
        Combo old=combos.get(p.getUUID());
        if(old!=null && now<old.next) return;
        int step=old==null || now-old.next>16?0:(old.step+1)%4;
        combos.put(p.getUUID(),new Combo(now+(step==3?13:7),step));
        Vec3 aim=p.getLookAngle().normalize();
        Vec3 right=Vec3.directionFromRotation(0,p.getYRot()+90);
        Vec3 up=right.cross(aim).normalize();
        Vec3 axis=switch(step){
            case 0 -> right.add(up.scale(.72)).normalize();
            case 1 -> right.scale(-1).add(up.scale(.72)).normalize();
            case 2 -> right;
            default -> up;
        };
        Stroke s=new Stroke(p.getUUID(),p.level().dimension().location(),p.getEyePosition().add(0,-.28,0),aim,axis,step,DomainManager.layers(p));
        casts.add(new Cast(p,s));
        Sync.show(s,p.serverLevel());
        p.level().playSound(null,p.blockPosition(),SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.65f,step==3?.65f:1.35f-step*.14f);
    }
    static void tick(){if(!casts.isEmpty()) casts.removeIf(Cast::advance);}
    static final class Cast {
        final ServerPlayer p;
        final Stroke s;
        final ServerLevel world;
        final Set<UUID> hit=new HashSet<>();
        final float power;
        int age;
        Cast(ServerPlayer p,Stroke s){
            this.p=p;this.s=s;world=p.serverLevel();
            float base=(float)max(5,p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE));
            power=base*(s.step==3?1.9f:s.step==2?1.2f:1f)*(1+.06f*max(0,s.stacks));
        }
        static boolean canHit(ServerPlayer attacker, LivingEntity target) {
            if (target == attacker || !target.isAlive() || target.isSpectator()
                    || !target.isAttackable() || attacker.isAlliedTo(target)) return false;
            if (target instanceof Player other)
                return !other.isCreative() && attacker.serverLevel().getServer().isPvpAllowed()
                    && attacker.canHarmPlayer(other);
            if (!(target instanceof Mob)) return false;
            if (target instanceof TamableAnimal pet && pet.isTame()) return false;
            if (target instanceof AbstractHorse horse && horse.isTamed()) return false;
            return !(target instanceof OwnableEntity owned && owned.getOwnerUUID() != null);
        }

        boolean advance(){
            if(!p.isAlive() || p.isRemoved() || p.level()!=world || ++age>s.duration()) return true;
            if(age>3 && !s.wave()) return true;
            if(s.serpent() && age>16)return true;
            Vec3 mid=s.sweep()?s.origin:s.origin.add(s.point(age,0));
            double range=s.sweep()?s.radius()+.4:4.6;
            for(LivingEntity mob:world.getEntitiesOfClass(LivingEntity.class,new AABB(mid,mid).inflate(range))){
                if(hit.contains(mob.getUUID()) || !canHit(p,mob)) continue;
                AABB box=mob.getBoundingBox().inflate(s.wyrm()?.49:.28);
                int count=s.sweep()?16:s.serpent()?4:25;
                for(int i=0;i<count;i++){
                    Vec3 a,b;
                    if(s.sweep()){
                        // Sample the full sector across three ticks, including ankle-height mobs.
                        int k=(age-1)*15+i;
                        double t=1-2*k/45.;
                        if(s.step==1)t=-t;
                        Vec3 dir=s.arc(t,0);
                        Vec3 up=s.horizontal().cross(s.aim).normalize();
                        double lift=max(-1.45,min(1.45,mob.getBoundingBox().getCenter().subtract(s.origin).dot(up)));
                        a=s.origin.add(up.scale(lift));
                        b=a.add(dir);
                    }else if(s.serpent()){
                        a=s.origin.add(s.snake(age-1+i*.25));
                        b=s.origin.add(s.snake(age-1+(i+1)*.25));
                    }else{
                        double t=1-i/12.;
                        if(age<=3 && (i<(age-1)*8 || i>age*8))continue;
                        b=s.origin.add(s.point(age,t));
                        a=age<=3?s.origin:b.subtract(s.aim.scale(.91));
                    }
                    var cut=box.clip(a,b);
                    if(cut.isEmpty() && !box.contains(a) && !box.contains(b))continue;
                    Vec3 impact=cut.orElse(box.contains(a)?a:b);
                    if(world.clip(new ClipContext(s.origin,impact,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()!=HitResult.Type.MISS)continue;
                    hit.add(mob.getUUID());
                    if(mob.hurt(world.damageSources().indirectMagic(p,p),power))
                        DomainManager.mark(p,mob,s.step==3);
                    break;
                }
            }
            return false;
        }
    }
}
