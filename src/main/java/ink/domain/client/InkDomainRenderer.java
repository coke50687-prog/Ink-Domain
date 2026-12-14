package ink.domain.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import ink.domain.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import java.util.*;
import static java.lang.Math.*;

@Mod.EventBusSubscriber(modid=InkDomain.ID,value=Dist.CLIENT)
public final class InkDomainRenderer {
    @Mod.EventBusSubscriber(modid=InkDomain.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static class Setup {
        @SubscribeEvent public static void shaders(net.minecraftforge.client.event.RegisterShadersEvent e) throws java.io.IOException {
            e.registerShader(new net.minecraft.client.renderer.ShaderInstance(e.getResourceProvider(),
                new ResourceLocation(InkDomain.ID,"paper"),DefaultVertexFormat.POSITION), shader -> paper=shader);
        }
        @SubscribeEvent public static void setup(FMLClientSetupEvent e) {
            e.enqueueWork(() -> {
                ItemProperties.register(InkDomain.FAN.get(),new ResourceLocation(InkDomain.ID,"open"),
                    (s,l,p,i) -> InkFanItem.open(s)?1f:0f);
                Sync.receive=InkDomainRenderer::receive;
                Sync.stroke=s->{
                    var mc=Minecraft.getInstance();
                    if(mc.level!=null && mc.level.dimension().location().equals(s.dim()))
                        slashes.add(new Cut(s,mc.level.getGameTime()));
                };
            });
        }
    }
    // Local controls only. F9 cycles the scene, F10 measures ten seconds.
    static int mode;
    static boolean painting=true;
    static net.minecraft.client.renderer.ShaderInstance paper;
    static com.mojang.blaze3d.pipeline.TextureTarget scratch;
    static void release() {
        if(scratch!=null) { scratch.destroyBuffers(); scratch=null; }
    }
    static void paint(RenderLevelStageEvent e,Vec3 camera,double now) {
        if(!painting || mode!=0 || paper==null) return;
        var main=Minecraft.getInstance().getMainRenderTarget();
        if(GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING)!=main.frameBufferId
           || main.width<1 || main.height<1 || main.getDepthTextureId()<0) return;
        double strength=0;
        View anchor=null;
        boolean own=false;
        for(View v:views.values()) {
            int close=v.f.closing();
            double age=v.f.age()+now-v.stamp;
            double fade=close<0?smooth(age/24):smooth(close/24.0)*(1-smooth((age-close)/DomainManager.FADE));
            double opacity=fade*smooth((DomainManager.R-camera.distanceTo(v.f.center()))/2.5);
            if(opacity<=0) continue;
            var player=Minecraft.getInstance().player;
            boolean mine=player!=null && player.getUUID().equals(v.f.owner());
            // Anchor to the cast, never to the camera or the nearest moving player.
            if(anchor==null || (mine && !own) || (mine==own && v.f.id().compareTo(anchor.f.id())<0)) {
                anchor=v; own=mine;
            }
            strength=max(strength,opacity);
        }
        if(anchor==null || strength<.002) return;
        int w=main.width,h=main.height;
        boolean depth=GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        int read=GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER_BINDING);
        try {
            if(scratch==null || scratch.width!=w || scratch.height!=h) {
                release();
                scratch=new com.mojang.blaze3d.pipeline.TextureTarget(w,h,true,Minecraft.ON_OSX);
            }
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER,main.frameBufferId);
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER,scratch.frameBufferId);
            org.lwjgl.opengl.GL30.glBlitFramebuffer(0,0,w,h,0,0,w,h,
                GL11.GL_COLOR_BUFFER_BIT|GL11.GL_DEPTH_BUFFER_BIT,GL11.GL_NEAREST);
            main.bindWrite(false);
            RenderSystem.disableDepthTest();
            RenderSystem.disableBlend();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(()->paper);
            paper.setSampler("Scene",scratch.getColorTextureId());
            paper.setSampler("TerrainDepth",scratch.getDepthTextureId());
            paper.safeGetUniform("Amount").set((float)strength);
            Vec3 eyeLocal=camera.subtract(anchor.f.center());
            paper.safeGetUniform("EyeLocal").set((float)eyeLocal.x,(float)eyeLocal.y,(float)eyeLocal.z);
            int slot=0;
            for(int i=splashes.size()-1;i>=0 && slot<4;i--) {
                Splash impact=splashes.get(i);
                View v=views.get(impact.id);
                if(v==null) continue;
                double life=1-(now-v.stamp+v.f.age()-impact.age)/(impact.kind==2?8.0:5.0);
                if(life<=0) continue;
                var ent=Minecraft.getInstance().level.getEntity(impact.entity);
                Vec3 pos=(ent==null?v.f.center().add(impact.pos):ent.getBoundingBox().getCenter()).subtract(camera);
                paper.safeGetUniform("Hit"+slot++).set((float)pos.x,(float)pos.y,(float)pos.z,(float)life);
            }
            while(slot<4) paper.safeGetUniform("Hit"+slot++).set(0f,0f,0f,0f);
            paper.safeGetUniform("CameraInverse").set(new Matrix4f(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(e.getPoseStack().last().pose()).invert());
            var buf=Tesselator.getInstance().getBuilder();
            buf.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION);
            buf.vertex(-1,-1,0).endVertex(); buf.vertex(1,-1,0).endVertex();
            buf.vertex(1,1,0).endVertex(); buf.vertex(-1,1,0).endVertex();
            BufferUploader.drawWithShader(buf.end());
        } finally {
            main.bindWrite(false);
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER,read);
            if(depth) RenderSystem.enableDepthTest(); else RenderSystem.disableDepthTest();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
        }
    }
    static final String[] modes={"完整","轻量","隐藏特效"};
    static final long[] samples=new long[32768];
    static long last,elapsed,drawNs;
    static int count,visible;
    static boolean measuring;
    static void message(String text) {
        var mc=Minecraft.getInstance();
        if(mc.player!=null) mc.player.displayClientMessage(net.minecraft.network.chat.Component.literal("[墨境] "+text),false);
    }
    @SubscribeEvent public static void key(net.minecraftforge.client.event.InputEvent.Key e) {
        var mc=Minecraft.getInstance();
        if(e.getAction()!=1 || mc.screen!=null || mc.player==null) return;
        if(e.getKey()==org.lwjgl.glfw.GLFW.GLFW_KEY_F8) {
            painting=!painting;
            measuring=false;
            message(painting?"入画开启 · 完整模式生效":"入画关闭 · 保留领域景物");
        } else if(e.getKey()==org.lwjgl.glfw.GLFW.GLFW_KEY_F9) {
            mode=(mode+1)%3;
            measuring=false;
            message(modes[mode]+" · 伤害照常生效，F10 测帧");
        } else if(e.getKey()==org.lwjgl.glfw.GLFW.GLFW_KEY_F10) {
            count=visible=0; last=elapsed=drawNs=0; measuring=true;
            message(modes[mode]+" · 开始采样 10 秒，请匀速转身，保持相同路线");
        }
    }
    static void sample() {
        long now=System.nanoTime();
        if(last!=0) {
            samples[count++]=now-last;
            elapsed+=now-last;
            if(!views.isEmpty()) visible++;
            if(elapsed>=10000000000L || count==samples.length) {
                measuring=false;
                Arrays.sort(samples,0,count);
                message(String.format(Locale.ROOT,"%s · %.1f FPS · P95 %.1f ms · 最慢 %.1f ms · 绘制提交 %.2f ms/帧 · 有领域 %d%%",
                    modes[mode]+(mode==0 && painting?"·入画开":"·入画关"),count*1e9/elapsed,samples[(count-1)*95/100]/1e6,
                    samples[count-1]/1e6,drawNs/1e6/count,visible*100/count));
            }
        }
        last=now;
    }
    // Two sprays of five buds. Draw as one GUI batch, after the world pass.
    static final int[][] buds={{12,21},{22,29},{18,41},{29,45},{37,37},
        {42,23},{50,32},{60,28},{65,38},{76,42}};
    static final int[][] twigs={{-4,2,12,13,36,24},{12,13,24,19,25,19},
        {24,19,38,18,19,15},{38,18,52,24,15,11},{52,24,62,33,11,7},
        {62,33,78,43,7,1},{12,13,12,21,11,3},{24,19,20,33,16,10},
        {20,33,18,41,9,2},{20,33,22,29,7,2},{20,33,29,45,9,1},
        {24,19,32,32,12,7},{32,32,37,37,7,1},{38,18,42,23,7,2},
        {52,24,50,32,7,2},{52,24,60,28,7,2},{62,33,65,38,6,1}};
    static class Plum {
        final BufferBuilder buf=Tesselator.getInstance().getBuilder();
        final Matrix4f m;
        final double alpha;
        Plum(Matrix4f m,double alpha){this.m=m;this.alpha=alpha;}
        void v(double x,double y,int c){
            buf.vertex(m,(float)x,(float)-y,0).color(c>>16&255,c>>8&255,c&255,(int)(255*alpha)).endVertex();
        }
        void line(double x,double y,double u,double w,double a,double b,int c){
            double len=hypot(u-x,w-y),dx=(y-w)/len,dy=(u-x)/len;
            v(x+a*dx,y+a*dy,c);v(u+b*dx,w+b*dy,c);
            v(u-b*dx,w-b*dy,c);v(x-a*dx,y-a*dy,c);
        }
        void petal(double x,double y,double r,int c){
            v(x-r,y,c);v(x,y+r,c);v(x+r,y,c);v(x,y-r,c);
        }
        void paint(Sync.Frame f,double age){
            buf.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
            for(int[] a:twigs) line(a[0],a[1],a[2],a[3],a[4]/20.,a[5]/20.,INK);
            for(int i=0;i<10;i++){
                double x=buds[i][0],y=buds[i][1];
                petal(x,y,2.1,BLACK);petal(x,y,1.35,PAPER);
                if(i>=f.reeds().size()) continue;
                double t=smooth((age-f.reeds().get(i).born())/8);
                double r=t*(1+.25*sin(t*PI));
                for(int k=0;k<5;k++){
                    double a=i*2+k*TAU/5;
                    double px=x+2*r*cos(a),py=y+2*r*sin(a);
                    petal(px,py,2.2*r,0x772B2A);
                    petal(px,py,1.77*r,RED);
                }
                petal(x,y,1.2*r,PAPER);
            }
            BufferUploader.drawWithShader(buf.end());
        }
    }
    @SubscribeEvent public static void hud(net.minecraftforge.client.event.RenderGuiEvent.Post event){
        if(views.isEmpty() || mode==2) return;
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.level==null || mc.options.hideGui) return;
        for(View view:views.values()){
            Sync.Frame f=view.f;
            if(!mc.player.getUUID().equals(f.owner())) continue;
            double age=f.age()+mc.level.getGameTime()-view.stamp+(double)event.getPartialTick();
            double a=f.closing()<0?smooth(age/18):smooth(f.closing()/18.0)*(1-smooth((age-f.closing())/20));
            if(a<.01) continue;
            var g=event.getGuiGraphics();
            g.flush();
            Matrix4f m=new Matrix4f(g.pose().last().pose()).translate(0,g.guiHeight()-3,0);
            float size=min(1.35f,max(.68f,(g.guiWidth()/2f-98)/82f));
            if(g.guiWidth()<312) m.translate(0,-46,0);
            m.scale(size,size,1);
            boolean blend=GL11.glIsEnabled(GL11.GL_BLEND),cull=GL11.glIsEnabled(GL11.GL_CULL_FACE);
            boolean depth=GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
            var shader=RenderSystem.getShader();
            try{
                RenderSystem.enableBlend();RenderSystem.disableCull();RenderSystem.disableDepthTest();
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
                new Plum(m,a).paint(f,age);
            }finally{
                RenderSystem.setShader(()->shader);
                if(!blend) RenderSystem.disableBlend();
                if(cull) RenderSystem.enableCull();
                if(depth) RenderSystem.enableDepthTest();
            }
        }
    }
    record View(Sync.Frame f,long stamp) {}
    record Splash(UUID id,Vec3 pos,int age,int entity,int kind) {}
    static final Map<UUID,View> views=new HashMap<>();
    static final List<Splash> splashes=new ArrayList<>();
    static void receive(Sync.Frame f) {
        var level=Minecraft.getInstance().level;
        if (level==null || !level.dimension().location().equals(f.dimension())) return;
        views.put(f.id(),new View(f,level.getGameTime()));
        for (Sync.Hit hit:f.hits()) splashes.add(new Splash(f.id(),hit.pos(),f.age(),hit.entity(),hit.kind()));
    }
    @SubscribeEvent public static void unload(LevelEvent.Unload e) {
        if (e.getLevel().isClientSide()) { views.clear(); splashes.clear(); slashes.clear(); measuring=false; Minecraft.getInstance().execute(InkDomainRenderer::release); }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent e) {
        if (e.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        if(measuring) sample();
        if(views.isEmpty() && slashes.isEmpty()) return;
        var level=Minecraft.getInstance().level;
        if (level==null) return;
        double now=level.getGameTime()+(double)e.getPartialTick();
        views.values().removeIf(v -> now-v.stamp>30 || now<v.stamp ||
            (v.f.closing()>=0 && v.f.age()+now-v.stamp>=v.f.closing()+DomainManager.FADE));
        splashes.removeIf(s -> !views.containsKey(s.id) || views.get(s.id).f.age()-s.age>14);
        slashes.removeIf(c->now<c.start || now-c.start>c.s.duration());
        if ((views.isEmpty() && slashes.isEmpty()) || mode==2) return;
        long start=measuring?System.nanoTime():0;
        PoseStack pose=e.getPoseStack();
        Vec3 camera=e.getCamera().getPosition();
        boolean blend=GL11.glIsEnabled(GL11.GL_BLEND), cull=GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean depth=GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        int sr=GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), dr=GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int sa=GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), da=GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        var shader=RenderSystem.getShader();
        float[] color=RenderSystem.getShaderColor().clone();
        try {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShaderColor(1,1,1,1);
            if(!views.isEmpty()) paint(e,camera,now);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            for(Cut cut:slashes){
                Vec3 offset=cut.s.origin().subtract(camera);
                Matrix4f mat=new Matrix4f(pose.last().pose()).translate((float)offset.x,(float)offset.y,(float)offset.z);
                new InkDomainRenderer(now-cut.start,mat,offset.scale(-1)).slash(cut.s);
            }
            for (View v: views.values()) {
                Vec3 offset=v.f.center().subtract(camera);
                if (offset.lengthSqr()>84*84) continue;
                pose.pushPose();
                try {
                    pose.translate(offset.x,offset.y,offset.z);
                    new InkDomainRenderer(v.f,v.f.age()+now-v.stamp,pose.last().pose(),offset.scale(-1)).draw();
                } finally { pose.popPose(); }
            }
        } finally {
            RenderSystem.setShader(() -> shader);
            RenderSystem.setShaderColor(color[0],color[1],color[2],color[3]);
            RenderSystem.depthMask(depth);
            if (cull) RenderSystem.enableCull(); else RenderSystem.disableCull();
            RenderSystem.blendFuncSeparate(sr,dr,sa,da);
            if (blend) RenderSystem.enableBlend(); else RenderSystem.disableBlend();
            if(measuring) drawNs+=System.nanoTime()-start;
        }
    }

    static final int PAPER=0xF4F1EA, GREY=0x8C8C8C, INK=0x1E1E1E, BLACK=0x0D0D0D, RED=0xC83E37;
    static final Vec3 UP=new Vec3(0,1,0);
    static final double TAU=2*PI;
    final Sync.Frame frame;
    final double time,fade,r;
    final boolean light;
    final Matrix4f matrix;
    final Vec3 eye;
    final BufferBuilder b=Tesselator.getInstance().getBuilder();
    InkDomainRenderer(Sync.Frame frame,double age,Matrix4f matrix,Vec3 eye) {
        this.frame=frame; time=age; this.matrix=matrix; this.eye=eye; light=mode==1 || eye.lengthSqr()>36*36;
        int close=frame.closing();
        fade=close<0 ? smooth(age/24) : smooth(close/24.0)*(1-smooth((age-close)/DomainManager.FADE));
        r=DomainManager.R*sqrt(fade);
    }
    static double smooth(double t) { t=max(0,min(1,t)); return t*t*(3-2*t); }
    static Vec3 polar(double a,double r,double y) { return new Vec3(r*cos(a),y,r*sin(a)); }
    void vertex(Vec3 p,int color,double alpha) {
        double near=smooth((p.distanceToSqr(eye)-.25)/5);
        b.vertex(matrix,(float)p.x,(float)p.y,(float)p.z)
            .color(color>>16&255,color>>8&255,color&255,(int)(255*fade*near*min(1,max(0,alpha)))).endVertex();
    }
    void quad(Vec3 a,Vec3 d,Vec3 c,Vec3 h,int col,double alpha) {
        vertex(a,col,alpha); vertex(d,col,alpha); vertex(c,col,alpha); vertex(h,col,alpha);
    }
    void brush(Vec3 a,Vec3 d,double w,double end,int col,double alpha) {
        Vec3 side=d.subtract(a).cross(eye.subtract(a)).normalize();
        Vec3 s=side.scale(w),t=side.scale(end);
        quad(a.add(s),d.add(t),d.subtract(t),a.subtract(s),col,alpha);
    }
    void dot(Vec3 p,double size,int col,double alpha) {
        Vec3 axis=eye.subtract(p).normalize();
        Vec3 x=axis.cross(UP).normalize().scale(size),y=axis.cross(x).scale(.85);
        quad(p.add(x),p.add(y),p.subtract(x),p.subtract(y),col,alpha);
    }
    record Cut(Stroke s,long start){}
    static final List<Cut> slashes=new ArrayList<>();
    @SubscribeEvent public static void click(net.minecraftforge.client.event.InputEvent.InteractionKeyMappingTriggered e){
        var mc=Minecraft.getInstance();
        if(!e.isAttack() || mc.player==null || mc.screen!=null || mc.player.isSpectator() || mc.player.isUsingItem()
            || !mc.player.getMainHandItem().is(InkDomain.FAN.get()))return;
        if(mc.hitResult!=null && mc.hitResult.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK)return;
        e.setCanceled(true);e.setSwingHand(true);
        Sync.request();
    }
    @SubscribeEvent public static void hand(net.minecraftforge.client.event.RenderHandEvent e){
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.level==null || e.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND
            || !e.getItemStack().is(InkDomain.FAN.get()))return;
        for(int i=slashes.size()-1;i>=0;i--){
            Cut c=slashes.get(i);
            if(!c.s.caster().equals(mc.player.getUUID()))continue;
            double t=(mc.level.getGameTime()-c.start+e.getPartialTick())/6.;
            if(t<0 || t>=1)return;
            float weight=(float)sin(PI*t), sweep=(float)(1-2*smooth(t*1.48))*weight;
            int step=c.s.step();
            boolean left=mc.player.getMainArm()==net.minecraft.world.entity.HumanoidArm.LEFT;
            float hand=left?-1:1;
            float x=step==3?0:step==1?-sweep:sweep;
            float y=step==2?0:sweep;
            PoseStack m=e.getPoseStack();
            m.pushPose();
            try {
                m.translate(hand*(.53-.26*weight)+.32*x,-.48+.18*weight+.25*y,-.73-.18*weight);
                m.mulPose(com.mojang.math.Axis.YP.rotationDegrees(hand*35+45*x));
                m.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-22*weight+52*y));
                m.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(-hand*18*weight+47*x));
                mc.gameRenderer.itemInHandRenderer.renderItem(mc.player,e.getItemStack(),
                    left?net.minecraft.world.item.ItemDisplayContext.FIRST_PERSON_LEFT_HAND:net.minecraft.world.item.ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,
                    left,m,e.getMultiBufferSource(),e.getPackedLight());
                e.setCanceled(true);
            } finally {m.popPose();}
            return;
        }
    }
    InkDomainRenderer(double age,Matrix4f m,Vec3 eye){
        this.frame=null;time=age;matrix=m;this.eye=eye;light=mode==1;r=0;fade=1;
    }
    void slash(Stroke s){
        b.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        double alpha=smooth((s.duration()-time)/2.6);
        if(s.sweep()) {
            double progress=min(1,time/3.);
            Vec3 up=s.horizontal().cross(s.aim()).normalize();
            int n=light?42:72;
            for(int i=0;i<n && i<n*progress;i++){
                double u=(double)i/n,v=min(progress,(i+1.)/n);
                double sign=s.step()==1?-1:1;
                Vec3 a=s.point(time,sign*(1-2*u)),d=s.point(time,sign*(1-2*v));
                double w=(s.step()==2?.21:.15)*pow(sin(PI*(u+v)*.5),.58);
                double ink=alpha*(.62+.38*smooth(1-(progress-v)));
                Vec3 edge=up.scale(w);
                quad(a.add(edge),d.add(edge),d.subtract(edge),a.subtract(edge),BLACK,ink);
                brush(a.add(edge.scale(.62)),d.add(edge.scale(.62)),.016,.015,PAPER,ink*.87);
                if(i%5!=0)brush(a.subtract(edge.scale(1.26)),d.subtract(edge.scale(1.26)),.022,.018,INK,ink*.64);
                if(i%4==0)dot(a.add(edge.scale(2.8*sin(i*3.4))),w*.29,INK,ink);
            }
        } else if(s.serpent()) {
            double tip=min(time,16),tail=max(0,time-(s.wyrm()?11:9));
            Vec3 head=s.snake(tip),prev=head;
            int n=light?32:60;
            double thick=s.wyrm()?.32:.052;
            for(int i=1;i<=n;i++){
                double t=(double)i/n;
                Vec3 next=s.snake(tip+(tail-tip)*t);
                double w=thick*pow(1-t,.66);
                brush(prev,next,thick*pow(1-(i-1.)/n,.66),w,BLACK,alpha);
                if(s.wyrm()){
                    Vec3 lift=s.axis().scale(w*.57);
                    brush(prev.add(lift),next.add(lift),w*.12,w*.10,GREY,alpha*.72);
                    if(i%5==0)brush(next,next.add(s.axis().scale(w*1.72)).subtract(s.aim().scale(.3)),w*.33,0,INK,alpha);
                }
                prev=next;
            }
            if(s.wyrm() && tip>.05){
                Vec3 front=head.subtract(s.snake(tip-.05)).normalize();
                Vec3 side=front.cross(s.axis()).normalize(),up=side.cross(front).normalize();
                if(!light)portrait(head,front,side,up);
                else if(light){
                    brush(head,head.add(front.scale(.68)),.37,.16,BLACK,alpha);
                    for(int sign:new int[]{-1,1}){
                        Vec3 horn=head.add(side.scale(sign*.23));
                        brush(horn,horn.add(up.scale(.54)).subtract(front.scale(.46)),.072,0,BLACK,alpha);
                        dot(horn.add(front.scale(.24)),.08,RED,alpha);
                    }
                }
            } else dot(head,.083,BLACK,alpha);
        } else {
            for(int i=0;i<40;i++){
                double t=1-i*.05;
                if(i>time*40/3)break;
                Vec3 a=s.point(time,t),d=s.point(time,t-.05);
                double w=(s.step()==3?.42:.28)*sin(PI*(i+.5)/40);
                Vec3 back=s.aim().scale(-w);
                quad(a,d,d.add(back),a.add(back),BLACK,alpha*.94);
                brush(a,d,.019,.018,PAPER,alpha);
                if(i%3==0) dot(a.add(back.scale(1.5+.63*sin(i*5))),w*.19,INK,alpha*.82);
                if(s.wave())brush(a.add(back),d.add(back),w*.14,w*.13,GREY,alpha*.62);
            }
        }
        BufferUploader.drawWithShader(b.end());
    }
    void draw() {
        if (fade<.003) return;
        b.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        sky(); mirror();
        if (!light) { grove(); pavilion(); }
        bamboo();
        animals();
        if(!light) { bloom(); atmosphere(); }
        BufferUploader.drawWithShader(b.end());
    }

    static final class Dome {
        static final Vec3[][] points=new Vec3[97][12];
        static {
            for(int i=0;i<=96;i++) {
                double a=i*TAU/96;
                for(int j=0;j<12;j++) {
                    double h=(j-1)*PI/16;
                    if(j>=10) h=.19+.065*sin(5*a+(j-10)*2)+.075*abs(sin(8*a+j-10))
                        +.023*cos(23*a)+.014*sin(51*a)+.14*(j-10);
                    points[i][j]=polar(a,cos(h),sin(h));
                }
            }
        }
    }
    void skyPoint(int i,int j,int col,double opacity) {
        Vec3 p=Dome.points[i][j];
        b.vertex(matrix,(float)(r*p.x),(float)(r*p.y),(float)(r*p.z))
            .color(col>>16&255,col>>8&255,col&255,(int)(opacity*fade*255)).endVertex();
    }
    void sky() {
        int step=light?3:1;
        for(int i=0;i<96;i+=step) {
            int next=i+step;
            for(int j=0;j<9;) {
                int k=j<3?j+1:min(9,j+(light?6:3));
                int lo=j<2?INK:j==2?GREY:PAPER, hi=k<2?INK:k==2?GREY:PAPER;
                double l=j<2?.33:j==2?.14:.095,h=k<2?.33:k==2?.14:.095;
                skyPoint(i,j,lo,l); skyPoint(next,j,lo,l);
                skyPoint(next,k,hi,h); skyPoint(i,k,hi,h);
                j=k;
            }
            for(int j=11;j>=10;j--) {
                skyPoint(i,1,PAPER,.025); skyPoint(next,1,PAPER,.025);
                skyPoint(next,j,j==11?GREY:INK,.23); skyPoint(i,j,j==11?GREY:INK,.23);
            }
        }
    }
    // Ink falls, breaks into small strokes, then returns to the seal on closing.
    void bloom() {
        if(frame.closing()<0){
            for(int i=0;i<32;i++){
                double t=(time-9-i%3*.45)/(10+i%6);
                if(t<=0 || t>=1)continue;
                double a=i*2.4,radius=.32+(2.1+i%7*.44)*t*(2-t);
                Vec3 tip=polar(a,radius,.09+4*t*(1-t)*(.32+i%5*.21));
                brush(tip,tip.add(polar(a,-.64*(1-t),.26*(2*t-1))),.083*(1-t),0,BLACK,1-t*t);
                dot(tip.add(polar(a,.23,.06)),.06*(1-t),INK,1-t);
            }
            if(time>10)return;
        }
        double t=frame.closing()<0?time/15:1-(time-frame.closing())/20;
        if(t<0 || t>1) return;
        Vec3 drop=new Vec3(0,7*(1-smooth(t*1.55))+.14,0);
        dot(drop,.28,BLACK,.94);
        brush(drop,drop.add(0,1.1,0),.14,0,INK,.68);
        if(frame.closing()<0)return;
        for(int i=0;i<28;i++) {
            double a=i*2.4, q=smooth((t-.44)*1.8);
            Vec3 end=polar(a,(3+i%7)*q,.12+sin(q*PI)*(1+i%4*.5));
            brush(end,end.add(polar(a,.75,.32)),.085,0,INK,1-q);
        }
    }
    void atmosphere() {
        var mc=Minecraft.getInstance();
        var player=mc.player;
        if(player==null || mc.level==null) return;
        if(mc.level.isRaining()) for(int i=0;i<64;i++){
            double y=12-((time*.53+i*1.77)%12);
            Vec3 tip=polar(i*2.4,2+15*((i*.618)%1),y);
            brush(tip,tip.add(.045,.62,0),.017,0,INK,.53);
        }
        for(int i=0;i<14;i++) {
            double q=(time/105+i*.618)%1;
            Vec3 leaf=polar(i*2.4+q*.32,13+sin(i+time*.04),6*(1-q));
            Vec3 v=polar(time*.1+i,.18,.07);
            brush(leaf.subtract(v),leaf,0,.055,INK,.63);
            brush(leaf,leaf.add(v),.055,0,INK,.63);
        }
        Vec3 foot=player.position().subtract(frame.center());
        if(foot.length()>20) return;
        if(player.onGround() && player.getDeltaMovement().horizontalDistanceSqr()>.0002) {
            double q=(time%14)/14;
            for(int i=0;i<32;i++) {
                Vec3 a=foot.add(polar(i*TAU/32,.28+q*.96,.045));
                Vec3 b=foot.add(polar((i+1)*TAU/32,.28+q*.96,.045));
                brush(a,b,.019,.019,INK,.66*(1-q));
            }
        }
        if(player.getMainHandItem().is(InkDomain.FAN.get())) return;
        float swing=player.getAttackAnim((float)(time-floor(time)));
        if(swing>0 && swing<1) {
            Vec3 look=player.getLookAngle(),side=look.cross(UP).normalize();
            Vec3 pivot=foot.add(0,player.getEyeHeight()-.3,0);
            for(int i=0;i<12;i++){
                double a=swing*2.2-1.05-i*.076;
                Vec3 x=pivot.add(look.scale(1.55*cos(a))).add(side.scale(1.55*sin(a))).add(0,-.35*a,0);
                double b=a-.076;
                Vec3 y=pivot.add(look.scale(1.55*cos(b))).add(side.scale(1.55*sin(b))).add(0,-.35*b,0);
                brush(x,y,.058*(12-i)/12,.058*(11-i)/12,INK,.68*(1-swing));
            }
        }
    }
    void inkFlower(double y){
        double open=smooth((time-6)/19), size=.52+.29*open;
        double spin=time*TAU/720;
        int n=light?24:48;
        for(int i=0;i<n;i++){
            double a=TAU*i/n,b=TAU*(i+1)/n;
            double u=a+spin,v=b+spin;
            Vec3 o=new Vec3(0,y,0);
            int c=i<n/2?INK:PAPER;
            quad(o,polar(u,size,y),polar(v,size,y),o,c,.29);
            quad(polar(u,size,y),polar(v,size,y),polar(v,size+.023,y),polar(u,size+.023,y),INK,.24);
        }
        for(int k=0;k<2;k++){
            Vec3 center=polar(spin+k*PI,size*.5,y+.001);
            for(int j=0;j<3;j++){
                double radius=size*(j==0?.5:j==1?.135:.064);
                int col=j==2?RED:((k+j)%2==0?INK:PAPER);
                for(int i=0;i<n/2;i++){
                    double a=spin+k*PI+PI+i*TAU/n*(j==0?1:2);
                    quad(center,center.add(polar(a,radius,0)),center.add(polar(a+TAU/n*(j==0?1:2),radius,0)),center,col,j==0?.32:.46);
                }
            }
        }
        if(time>=37 || frame.closing()>=0)return;
        double wash=1-smooth((time-21)/16);
        for(int k=0;k<5;k++){
            double t=smooth((time-9-k*.55)/11), a=k*TAU/5+.16;
            Vec3 left=null,right=null,mid=null;
            for(int i=0;i<=14;i++){
                double f=i/14., arch=sin(PI*f), w=pow(max(0,arch),.68)*(.19+.23*f+.25*t);
                double radius=.29+(.16+1.58*t)*f+.23*arch;
                Vec3 m=polar(a+.09*f*f,radius,y+.018+f*(.94-.82*t)+arch*.15);
                Vec3 edge=polar(a+PI/2,w,.11*arch);
                Vec3 l=m.add(edge),h=m.add(-edge.x,edge.y,-edge.z);
                if(i>0){
                    quad(left,l,m,mid,BLACK,.81*wash);
                    quad(mid,m,h,right,INK,.53*wash);
                    brush(mid,m,.015*(1-f),.012*(1-f),PAPER,.74*wash);
                }
                left=l;right=h;mid=m;
            }
        }
    }

    void mirror() {
        double y=.035;
        int segments=light?40:80;
        for (int i=0;i<segments;i++) {
            double a=i*TAU/segments,d=(i+1)*TAU/segments;
            Vec3 o=new Vec3(0,y,0);
            quad(o,polar(a,r,y),polar(d,r,y),o,PAPER,.115);
            for (int j=0;j<(light?3:5);j++) {
                double t=j<2?1-j*.023:(time/75+(j-2)/3.0)%1;
                double radius=r*t,width=j==0?.11+.05*sin(7*a):.036;
                quad(polar(a,radius,y),polar(d,radius,y),polar(d,radius-width,y),polar(a,radius-width,y),
                    INK,j<2?.62:.45*(1-t));
            }
        }
        inkFlower(y+.004);
        if(!light && time>28) rainRings(y+.009);
    }
    void rainRings(double y){
        long seed=frame.id().getLeastSignificantBits();
        for(int slot=0;slot<7;slot++){
            double clock=(time-28+slot*9)/63;
            long cycle=(long)floor(clock);
            double t=(clock-cycle)*1.85;
            if(t>=1 || time-28<t*63/1.85)continue;
            long hash=(seed+slot*748796405L+cycle*2891336453L)*0x9E3779B97F4A7C15L;
            double radius=.4+.65*((hash>>>24)&255)/255.;
            Vec3 center=polar(TAU*((hash>>>32)&65535)/65536.,2+15*sqrt((hash&65535)/65536.),y);
            for(int k=0;k<2;k++){
                double u=t-.18*k;
                if(u<=0)continue;
                double size=radius*(.06+sqrt(u)),w=.024*(1-u);
                for(int i=0;i<24;i++){
                    double a=i*TAU/24,b=(i+1)*TAU/24;
                    quad(center.add(polar(a,size,0)),center.add(polar(b,size,0)),
                        center.add(polar(b,size-w,0)),center.add(polar(a,size-w,0)),INK,
                        (.48-.2*k)*smooth(u*14)*(1-u));
                }
            }
        }
    }
    void grove() {
        for (int i=0;i<7;i++) {
            double a=.62+i*.79;
            for (int j=-1;j<=(i%3==0?1:0);j++) {
                Vec3 root=polar(a+j*.042,(14+2*sin(5*a+j))*sqrt(fade),0);
                double height=(5.9+1.65*sin(i*7+j*3))*smooth(fade);
                Vec3 top=root.add(.52*j+.19*sin(time*.045+i),height,.33*cos(a));
                for (int n=0;n<8;n++) {
                    Vec3 p=root.lerp(top,n/8.0),q=root.lerp(top,(n+.97)/8);
                    double w=.071-n*.006;
                    brush(p,q,w,w*.85,INK,.63);
                    if (n<3 || (n+j)%2==0) continue;
                    double dir=a+PI/2+((n/2)%2)*PI;
                    Vec3 tip=q.add(polar(dir,1.06,.52+.1*sin(time*.08+i+n)).scale(fade));
                    brush(q,tip,.025,.007,BLACK,.65);
                    for (int k=0;k<5;k++) {
                        Vec3 bud=q.lerp(tip,.36+k*.15);
                        Vec3 end=bud.add(polar(dir+.55*cos(k*4),.7,k%2==0?-.45:.28).scale(fade));
                        Vec3 mid=bud.lerp(end,.37).add(0,.075,0);
                        brush(bud,mid,.006,.068,INK,.67);
                        brush(mid,end,.068,0,INK,.67);
                    }
                }
            }
        }
    }
    Vec3 house(double x,double y,double z) {
        return new Vec3((15+z)*sqrt(fade),y*smooth(fade),x);
    }
    void pavilion() {
        for(int side:new int[]{-1,1}) {
            for(int j:new int[]{-1,1})
                brush(house(j*1.85,0,side*1.55),house(j*1.85,3.35,side*1.55),.095,.078,BLACK,.78);
            for(double y:new double[]{.23,1.04,3.19})
                brush(house(-2.22,y,side*1.55),house(2.22,y,side*1.55),.09,.09,INK,.8);
            for(int sign:new int[]{-1,1}) {
                Vec3 top=house(sign*2.37,3.48,side*2.05);
                Vec3 lamp=top.add(.07*sin(time*.08+sign),-.53*fade,0);
                brush(top,lamp,.012,.012,INK,.9);
                brush(lamp.add(0,.17,0),lamp.add(0,-.17,0),.135,.135,INK,.92);
                double lit=frame.reeds().size()>=10?smooth((time-frame.reeds().get(9).born()-4*(side+1)-2*(sign+1))/8):0;
                brush(lamp.add(0,.115,0),lamp.add(0,-.115,0),.102,.102,lit>.2?0xFFDDA0:PAPER,.94);
                if(lit>0) dot(lamp,.41,0xFFAD56,.24*lit);
                brush(lamp.add(0,-.17,0),lamp.add(0,-.41,0),.022,0,BLACK,.8);
            }
            for(int i=-12;i<12;i++) {
                double u=i/12.0,v=(i+1)/12.0;
                Vec3 a=house(3*u,3.36+.57*pow(u,6),side*2.4);
                Vec3 d=house(3*v,3.36+.57*pow(v,6),side*2.4);
                quad(a,d,house(.8*v,5.0,0),house(.8*u,5.0,0),INK,.76);
                brush(a,d,.07,.07,BLACK,.92);
                if(i%2==0) brush(a,house(.8*u,5.0,0),.018,.009,GREY,.51);
            }
        }
        brush(house(-1,5,0),house(1,5,0),.09,.09,BLACK,.85);
        brush(house(0,5,0),house(0,5.64,0),.14,.012,INK,.86);
    }

    Vec3 spine(double t) {return Flight.spine(frame.flights(),t);}
    void bamboo() {
        for(Sync.Reed shoot:frame.reeds()) {
            double age=time-shoot.born();
            if(age<0) continue;
            Vec3 root=shoot.root();
            double seed=root.x*17.1+root.z*11.8+shoot.born();
            double pool=.58*smooth(age/7)*fade;
            for(int k=0;k<9;k++) {
                double a=k*TAU/9;
                Vec3 o=root.add(0,.025,0);
                quad(o,o.add(polar(a,pool,0)),o.add(polar(a+TAU/9,pool,0)),o,INK,.45);
            }
            for(int j=0;j<(light?1:shoot.kind());j++) {
                double grow=smooth((age-6-j*2)/19)*fade;
                if(grow<=0) continue;
                double angle=seed+j*2.4;
                double height=2.35+.5*sin(angle)+.72*shoot.kind();
                Vec3 axis=polar(angle,.4+.39*j+.09*sin(time*.07+angle),height);
                for(int k=0;k<7 && k<7*grow;k++) {
                    Vec3 p=root.add(axis.scale(k/7.0)),q=root.add(axis.scale(min(grow,(k+.96)/7)));
                    double w=.057-.004*k;
                    brush(p,q,w,w*.91,INK,.82);
                    if(k<3 || k%2==0 && light) continue;
                    double f=smooth((7*grow-k)*.82);
                    double a=angle+k*2.5;
                    Vec3 tip=q.add(polar(a,.63*f,.29*f));
                    brush(q,tip,.019,0,INK,.85);
                    for(int n=-1;n<=1;n++){
                        Vec3 bud=q.lerp(tip,.78+.19*n);
                        Vec3 end=bud.add(polar(a+n*.65,.53*f,(.06-.31*abs(n))*f));
                        Vec3 mid=bud.lerp(end,.38).add(0,.065*f,0);
                        brush(bud,mid,0,.052*f,INK,.85);
                        brush(mid,end,.052*f,0,INK,.85);
                    }
                }
            }
        }
    }
    // Reuse scratch arrays on the render thread. Sort the visible faces locally
    // because the surrounding ink pass intentionally has depth writes disabled.
    private static final Vec3[] points=new Vec3[DragonMesh.XYZ.length/3];
    private static final long[] order=new long[DragonMesh.FACES.length/5];
    private static final int[] tones=new int[order.length];
    private static final int[] shades={22,13,44,210};

    void portrait(Vec3 head,Vec3 front,Vec3 side,Vec3 up) {
        Vec3 view=eye.subtract(head).normalize();
        for(int sign:new int[]{-1,1}) {
            for(int i=0;i<7;i++){
                Vec3 start=head.add(side.scale(sign*.34)).add(up.scale(.32-i*.095));
                Vec3 mid=start.subtract(front.scale(.57)).add(side.scale(sign*(.28+.065*sin(time*.29+i))));
                Vec3 end=mid.subtract(front.scale(.76+.19*cos(i))).add(up.scale(.22*sin(i+time*.24)));
                brush(start,mid,.107,.066,INK,.93);
                brush(mid,end,.067,0,i%3==0?0x494742:BLACK,.87);
            }
        }
        float[] xyz=DragonMesh.XYZ;
        for(int i=0;i<points.length;i++){
            double x=xyz[i*3],y=xyz[i*3+1],z=xyz[i*3+2];
            points[i]=new Vec3(head.x+side.x*x+up.x*y+front.x*z,
                head.y+side.y*x+up.y*y+front.y*z,head.z+side.z*x+up.z*y+front.z*z);
        }
        int[] faces=DragonMesh.FACES;
        int visible=0;
        for(int i=0;i<faces.length;i+=5) {
            Vec3 a=points[faces[i+1]],v=points[faces[i+2]],c=points[faces[i+3]],d=points[faces[i+4]];
            // The side/up/front basis reverses the winding of the exported OBJ.
            Vec3 normal=c.subtract(a).cross(v.subtract(a));
            if(normal.dot(eye.subtract(a))<=0) continue;
            int ink=shades[faces[i]]+(int)(17*max(0,normal.normalize().y));
            tones[i/5]=ink*0x010101;
            double depth=(a.x+v.x+c.x+d.x-4*head.x)*view.x+(a.y+v.y+c.y+d.y-4*head.y)*view.y+
                         (a.z+v.z+c.z+d.z-4*head.z)*view.z;
            order[visible++]=((long)(depth*100000)<<32)|(long)i;
        }
        Arrays.sort(order,0,visible);
        for(int j=0;j<visible;j++) {
            int i=(int)order[j];
            quad(points[faces[i+1]],points[faces[i+2]],points[faces[i+3]],points[faces[i+4]],tones[i/5],1);
        }
        for(int sign:new int[]{-1,1}) {
            Vec3 outward=side.scale(sign);
            if(view.dot(outward)+.62*view.dot(front)>-.045) {
                Vec3 iris=head.add(front.scale(.335)).add(outward.scale(.388)).add(up.scale(.136));
                Vec3 slant=front.scale(.11).subtract(up.scale(.047));
                brush(iris.subtract(slant),iris,.006,.055,RED,1);
                brush(iris,iris.add(slant),.055,.004,RED,1);
                dot(iris,.024,PAPER,.96);
            }
            if(view.dot(outward)<-.38) continue;
            Vec3 last=head.add(front.scale(.852)).add(outward.scale(.247)).add(up.scale(.033));
            for(int j=1;j<=14;j++) {
                double t=j/14.;
                Vec3 tip=head.add(front.scale(.852+.32*sin(PI*t)-1.91*t*t))
                    .add(outward.scale(.247+.98*sin(2.14*t)))
                    .add(up.scale(.24*sin(6*t+time*.17)*t-.28*t));
                brush(last,tip,.036*(1.07-t),.036*(1-t),INK,.91);
                last=tip;
            }
        }
    }

    void animals() {
        double growth=0;
        for(Sync.Reed shoot:frame.reeds()) growth+=smooth((time-shoot.born())/18);
        growth=min(10,growth);
        int segments=54+(int)(growth*(light?1.8:4.2));
        Vec3 head=spine(time),prev=head;
        Vec3 forward=head.subtract(spine(time-.35)).normalize();
        Vec3 side=forward.cross(UP).normalize();
        Vec3 up=side.cross(forward).normalize();
        double width=.42;
        Vec3 edge=forward.cross(eye.subtract(head)).normalize();
        Vec3 left=head.add(edge.scale(width)), right=head.subtract(edge.scale(width));
        for (int i=1;i<=segments;i++) {
            double t=(double)i/segments;
            Vec3 p=Flight.body(frame.flights(),time,growth,side,t);
            double w=Flight.width(t);
            Vec3 tangent=prev.subtract(p).normalize();
            Vec3 next=tangent.cross(eye.subtract(p)).normalize();
            if(edge.dot(next)<0) next=next.scale(-1);
            edge=edge.lerp(next,.72).normalize();
            Vec3 l=p.add(edge.scale(w)), rr=p.subtract(edge.scale(w));
            quad(left,l,rr,right,BLACK,1-(.83-.024*growth)*t*t);
            left=l; right=rr;
            if(!light && (i==segments/6 || i==segments/2)) {
                for(int sign:new int[]{-1,1}) {
                    Vec3 knee=p.add(side.scale(.68*sign)).subtract(up.scale(.35));
                    Vec3 claw=knee.add(tangent.scale(.44)).subtract(up.scale(.46));
                    brush(p,knee,.13,.095,INK,.94);
                    brush(knee,claw,.095,.062,INK,.94);
                    for(int k=-1;k<=1;k++)
                        brush(claw,claw.add(tangent.scale(.3)).add(side.scale(k*.15)).subtract(up.scale(.16)),.047,0,BLACK,.95);
                }
            }
            brush(prev.add(0,width*.62,0),p.add(0,w*.62,0),width*.18,w*.18,GREY,.59*(1-t));
            if (i%3==0) brush(p,p.add(up.scale(w*1.85)).subtract(forward.scale(.44)),w*.36,0,INK,.76*(1-t));
            prev=p; width=w;
        }
        if(!light && head.distanceToSqr(eye)<28*28 && side.lengthSqr()>.5) {
            portrait(head,forward,side,up);
        } else {
            Vec3 nose=head.add(forward.scale(.76));
            brush(head,nose,.52,.24,BLACK,.97);
            for (int sign:new int[]{-1,1}) {
                if(!light) for(int j=0;j<6;j++) {
                    Vec3 base=head.add(side.scale(.26*sign)).add(up.scale(.3-j*.09));
                    Vec3 bend=base.add(side.scale(sign*(.31+.09*sin(time*.2+j)))).subtract(forward.scale(.55));
                    brush(base,bend,.098,.058,INK,.89);
                    brush(bend,bend.subtract(forward.scale(.77)).add(up.scale(.22*sin(j+time*.21))),.061,0,INK,.71);
                }
                Vec3 horn=head.add(side.scale(.25*sign)).add(up.scale(.26));
                Vec3 fork=horn.add(up.scale(.57)).subtract(forward.scale(.56));
                brush(horn,fork,.106,.058,INK,1);
                brush(fork,fork.add(up.scale(.38)).subtract(forward.scale(.48)),.062,0,BLACK,.98);
                brush(fork,fork.add(side.scale(sign*.34)).add(up.scale(.36)),.056,0,BLACK,.98);
                Vec3 whisker=nose.add(side.scale(.84*sign)).add(up.scale(.12));
                brush(nose,whisker,.033,.018,INK,.96);
                brush(whisker,whisker.subtract(forward.scale(1.2)).subtract(up.scale(.31)),.018,0,INK,.78);
                dot(head.add(forward.scale(.35)).add(side.scale(sign*.315)).add(up.scale(.17)),.098,RED,1);
            }
        }
        for (Flight f:frame.flights()) {
            double t=time-f.start();
            if (f.dragon() || t<0 || t>f.duration()) continue;
            Vec3 p=f.at(time), trail=f.at(time-1);
            Vec3 s=p.subtract(trail).cross(UP).normalize();
            double a=smooth((12-t)/3);
            brush(trail,p,0,.093,INK,.62*a);
            brush(f.at(time-2),trail,0,.046,GREY,.36*a);
            for (int sign:new int[]{-1,1}) {
                Vec3 elbow=p.add(s.scale(sign*.43)).add(0,.2+.28*sin(t*1.6),0);
                Vec3 tip=elbow.add(s.scale(sign*.55)).add(0,.35*sin(t*1.6-.7),0);
                brush(p,elbow,.11,.073,BLACK,a);
                brush(elbow,tip,.075,0,INK,a);
            }
        }
        for (Splash splash:splashes) {
            if (!splash.id.equals(frame.id())) continue;
            double t=(time-splash.age)/12;
            if (t<0 || t>1) continue;
            if(t<.63 && splash.kind>0) {
                Vec3 cross=eye.subtract(splash.pos).cross(UP).normalize();
                Vec3 slash=cross.add(0,.85,0).scale(splash.kind==2?1.14:.66);
                Vec3 center=splash.pos.add(eye.subtract(splash.pos).normalize().scale(.53));
                Vec3 a=center.subtract(slash),b=center.add(slash);
                brush(a,center,0,.17,BLACK,1-t);
                brush(center,b,.17,0,BLACK,1-t);
                brush(a,center,0,.052,PAPER,1-t);
                brush(center,b,.052,0,PAPER,1-t);
            }
            for (int i=0;i<(splash.kind==2?28:12);i++) {
                Vec3 p=splash.pos.add(polar(i*2.4,t*(.7+i%5*.35),t*(1+i%6*.42)-2.3*t*t));
                dot(p,(.08+i%3*.046)*(1-t),i%3==0?GREY:BLACK,.96*(1-t));
            }
        }
    }
}
