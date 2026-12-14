#version 150
uniform sampler2D Scene;
uniform sampler2D TerrainDepth;
uniform float Amount;
uniform mat4 CameraInverse;
uniform vec4 Hit0,Hit1,Hit2,Hit3;
float hitMask(vec3 p,vec4 h){
 vec3 delta=(p-h.xyz)*vec3(1.0,.64,1.0);
 return h.w*(1.0-smoothstep(.43,.79,dot(delta,delta)));
}
in vec2 uv;
in vec3 ray;
in vec3 origin;
out vec4 fragColor;
float hash2(vec2 p){
 vec3 a=fract(p.xyx*vec3(.1031,.11369,.13787));
 a+=dot(a,a.yzx+19.19);
 return fract((a.x+a.y)*a.z);
}
float grain(vec2 p){
 vec2 i=floor(p),u=fract(p);u=u*u*(3.-2.*u);
 return mix(mix(hash2(i),hash2(i+vec2(1,0)),u.x),
 mix(hash2(i+vec2(0,1)),hash2(i+1.),u.x),u.y);
}
vec3 hills(vec3 dir){
 float y=dir.y;
 float q=atan(dir.x,dir.z);
 vec2 uv=vec2(12.*sin(q)+7.*cos(q),y*9.+3.*cos(q));
 float n=grain(uv)+.42*grain(uv*2.9)+.15*grain(uv*7.1);
 vec3 sky=mix(vec3(.93,.91,.83),vec3(.39,.61,.66),smoothstep(.1,1.45,y));
 sky+=(n-.75)*.095;
 vec3 col=sky;
 float stone=grain(uv*vec2(4.5,.62)+n*.65);
 for(int i=0;i<3;i++){
  float k=float(i);
  float u=q*(10.-2.*k)+k*3.7;
  float f=.5+.5*cos(u+.55*sin(3.*q+k));
  float top=.27-.082*k+(.54-.067*k)*pow(f,1.85)+.075*sin(q*17.+k)+.099*(n-.7);
  float rim=top-y;
  float mask=smoothstep(-.004,.007,rim);
  vec3 jade=mix(vec3(.15,.32,.38),vec3(.31,.57,.52),stone);
  jade+=(.047*sin(54.*rim+stone*6.)+.07*(n-.7))*smoothstep(0.,.18,rim);
  jade=mix(jade,vec3(.84,.88,.84),.68-.24*k);
  jade=mix(jade,sky,1.-smoothstep(.015,.39,y+.11*n));
  col=mix(col,jade,mask);
 }
 return col;
}
void main(){
 vec4 src=texture(Scene,uv);
 float z=texture(TerrainDepth,uv).r;
 vec3 paper=vec3(244,241,234)/255.0;
 vec3 ink=vec3(19,20,21)/255.0;
 float y=dot(src.rgb,vec3(.2126,.7152,.0722));
 float wash=smoothstep(.01,.98,y);
 vec3 art=mix(ink,paper,.055+.91*mix(y,wash,.44));
 art+=.065*(src.rgb-vec3(y));
 // Fixed world shell: sample the outward intersection relative to the cast.
 const float radius=64.0;
 vec3 viewDir=normalize(ray);
 float along=dot(origin,viewDir);
 float travel=sqrt(max(0.,along*along+radius*radius-dot(origin,origin)))-along;
 vec3 dir=normalize(origin+travel*viewDir);
 float d=length(dir-normalize(vec3(.32,.46,.94)));
 float aa=max(fwidth(d),.0006);
 vec4 world=CameraInverse*vec4(uv*2.-1.,2.*z-1.,1.);
 vec3 pos=world.xyz/max(.000001,world.w);
 bool highCloud=viewDir.y>.045 && pos.y>42. && src.b>src.r*.92 && src.b>.45;
 if(z>=.999999 || highCloud){
    art=mix(paper,hills(dir),.78);
    float sun=1.0-smoothstep(.126-aa,.126+aa,d);
    art=mix(art,vec3(200,62,55)/255.0,sun);
 } else {
    vec2 texel=1./vec2(textureSize(TerrainDepth,0));
    vec2 jump=abs(vec2(texture(TerrainDepth,uv+vec2(texel.x,0)).r,
                       texture(TerrainDepth,uv+vec2(0,texel.y)).r)-z);
    float outline=smoothstep(.052,.21,max(jump.x,jump.y)/max(1.-z,.00005));
    art=mix(art,ink,.65*outline);
    float stain=max(max(hitMask(pos,Hit0),hitMask(pos,Hit1)),max(hitMask(pos,Hit2),hitMask(pos,Hit3)));
    art=mix(art,ink,smoothstep(.0,.62,stain));
 }
 float fiber=fract(52.982*fract(dot(gl_FragCoord.xy,vec2(.06711,.00584))))-.5;
 vec2 edge=abs(uv*2.0-1.0);
 float margin=smoothstep(.73,1.02,max(edge.x,edge.y)+.024*fiber);
 float corner=smoothstep(1.03,1.41,length(edge));
 art=mix(art,ink,.13*margin+.20*corner);
 fragColor=vec4(mix(src.rgb,art+fiber*.015,Amount),src.a);
}
