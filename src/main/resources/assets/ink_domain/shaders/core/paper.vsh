#version 150
in vec3 Position;
out vec2 uv;
out vec3 origin;
out vec3 ray;
uniform mat4 CameraInverse;
uniform vec3 EyeLocal;
void main(){
 gl_Position=vec4(Position,1.0);
 uv=Position.xy*0.5+0.5;
 // Unproject two points using the same complete transform as the bamboo.
 vec4 a=CameraInverse*vec4(Position.xy,-1.0,1.0);
 vec4 b=CameraInverse*vec4(Position.xy,0.8,1.0);
 origin=EyeLocal+a.xyz/a.w;
 ray=b.xyz/b.w-a.xyz/a.w;
}
