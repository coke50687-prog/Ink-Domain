package ink.domain;

import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import static java.lang.Math.*;

public record Flight(boolean dragon, int start, Vec3 from, Vec3 control, Vec3 target) {
    public static float damage(int kills) { return 12f+min(10,max(0,kills)); }
    public static float strike(boolean dragon,int kills,double attack) {
        double scale=Double.isFinite(attack)?max(1,attack/8.0):1;
        return (float)((dragon?damage(kills):3f)*scale);
    }
    public static double span(double growth) { return 12+1.2*min(10,max(0,growth)); }
    public int dive() { return dragon ? 13 : 8; }
    public int duration() { return dragon ? 30 : 12; }

    public static Vec3 orbit(double age) {
        double a = age * .047;
        double r = 12 + 1.6 * sin(a * 3);
        return new Vec3(r * cos(a), 4.35 + 3.15 * cos(a * 2.4), r * sin(a));
    }

    public static Vec3 spine(java.util.List<Flight> paths,double t) {
        for(Flight f:paths)
            if(f.dragon && t>=f.start && t<=f.start+f.duration()) return f.at(t);
        return orbit(t);
    }
    public static Vec3 body(java.util.List<Flight> paths,double time,double growth,Vec3 side,double t) {
        return spine(paths,time-t*span(growth)).add(side.scale(.7*sin(t*14-time*.19)*sin(PI*t)))
              .add(0,.46*sin(t*15+time*.13)*sin(PI*t),0);
    }
    public static double width(double t){return .42*pow(1-t,.76);}
    public static float graze(int kills,double attack){return .4f*strike(true,kills,attack);}
    public static final int CONTACT_DELAY=16;
    public static boolean intersects(AABB box,Vec3[] line) {
        int n=line.length-2;
        AABB range=box.inflate(.56);
        for(int j=0;j<=n;j++) {
            Vec3 a=line[j], b=line[j+1];
            if(min(a.x,b.x)>range.maxX || max(a.x,b.x)<range.minX ||
               min(a.y,b.y)>range.maxY || max(a.y,b.y)<range.minY ||
               min(a.z,b.z)>range.maxZ || max(a.z,b.z)<range.minZ) continue;
            AABB narrow=box.inflate(.12+width(max(0,j-1)/(double)n));
            if(narrow.contains(a) || narrow.contains(b) || narrow.clip(a,b).isPresent()) return true;
        }
        return false;
    }
    public static Vec3 bezier(Vec3 a, Vec3 b, Vec3 c, double t) {
        return a.lerp(b,t).lerp(b.lerp(c,t),t);
    }

    public Vec3 at(double age) {
        double n = age - start;
        if (n <= dive()) return bezier(from,control,target,max(0,n/dive()));
        Vec3 exit = target.add(target.subtract(control).multiply(1,.06,1).normalize().scale(4));
        if (!dragon) return target.lerp(exit,(n-dive())/4);
        if (n <= 16) return target.lerp(exit,(n-13)/3);
        return bezier(exit, exit.add(0,11,0), orbit(start+30), min(1,(n-16)/14));
    }
}
