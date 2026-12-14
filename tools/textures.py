"""Python 3.8+, standard library only. Output: two transparent RGBA sprites."""
from pathlib import Path
from math import sin, cos, hypot, atan2
import struct, zlib

out = Path(__file__).resolve().parents[1] / 'src/main/resources/assets/ink_domain/textures/item'
out.mkdir(parents=True, exist_ok=True)
def dot(x,y,c):
    x,y = round(x),round(y)
    if 0<=x<32 and 0<=y<32:
        pixels[y][x] = bytes.fromhex(c+'ff')
def line(x,y,u,v,c):
    for i in range(81):
        dot(x+(u-x)*i/80,y+(v-y)*i/80,c)
def chunk(t,b):
    return struct.pack('>I',len(b))+t+b+struct.pack('>I',zlib.crc32(t+b))
def save(name):
    raw = b''.join(b'\0'+b''.join(row) for row in pixels)
    data = b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',32,32,8,6,0,0,0))
    (out/('ink_fan_'+name+'.png')).write_bytes(data+chunk(b'IDAT',zlib.compress(raw))+chunk(b'IEND',b''))

black,ink,grey,paper,red = '0D0D0D','1E1E1E','8C8C8C','F4F1EA','C83E37'
for opened in (True,False):
    pixels = [[bytes(4)]*32 for _ in range(32)]
    if opened:
        for i in range(-4,5):
            a=i*.276
            line(15.5,23,15.5+16*sin(a),23-16*cos(a),ink)
        for y in range(24):
            for x in range(32):
                r,a=hypot(x-15.5,23-y),atan2(x-15.5,23-y)
                if 8<=r<=17.6 and abs(a)<=1.11:
                    c = paper if int((a+1.11)*7.25)%2 else 'E0DDD4'
                    if y>=10+2*sin(x*.67): c='BDBDB6'
                    if y>=13+2*cos(x*.47): c=grey
                    if y>=16+3*sin(x*.4): c=ink
                    dot(x,y,black if r>16.6 or r<8.7 or abs(a)>1.05 else c)
        # Ink seal and plum blossom on the painted leaf.
        def emblem(cx,cy,r):
            for y in range(32):
                for x in range(32):
                    u,v=(x-cx)/r,(y-cy)/r
                    if hypot(u,v)>1: continue
                    dark=u<0
                    for sign in (-1,1):
                        dist=hypot(u,v-sign*.5)
                        if dist<.5: dark=sign<0
                        if dist<.18: dark=sign>0
                    dot(x,y,ink if dark or hypot(u,v)>.91 else paper)
        def plum(x,y,r):
            for k in range(5):
                dot(x+r*cos(k*1.257),y+r*sin(k*1.257),red)
            dot(x,y,paper)
        emblem(15.5,10,3.45)
        line(3,16,9,12,ink)
        plum(8,13,1.6)
        plum(22,11,1.3)
        line(15,23,16,23,grey)
        line(16,24,14,28,ink)
        line(14,27,15,29,grey)
        save('open')
    else:
        for i,c in enumerate([black,ink,grey,paper,ink,black]):
            line(8+i*.64,26,19+i,3+i*.43,c)
        for y in (9,17,23):
            x=8+(26-y)*.48
            line(x,y-1,x+4,y+1,ink)
        line(9,25,10,25,'B59C70')
        line(9,26,6,29,ink)
        line(6,28,4,30,grey)
        plum(17,11,1)
        save('closed')

