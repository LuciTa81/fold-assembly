"""Bake handset artwork and Quaternius Fish3 OBJ into indexed monochrome geometry."""
import json
import math
import sys
from pathlib import Path
from zipfile import ZipFile

assets = Path(__file__).parent / "glass/src/main/assets"
assets.mkdir(exist_ok=True, parents=True)


class Mesh:
    def __init__(self):
        self.vertices = {}
        self.paths = []
        self.part = 0

    def path(self, points, fill, stroke, closed=True):
        indices = []
        for xyz in points:
            key = (self.part, *(round(v, 5) for v in xyz))
            indices.append(self.vertices.setdefault(key, len(self.vertices)))
        self.paths.append([fill, stroke, int(closed), indices])

    def write(self, name):
        data = {"vertices": list(self.vertices), "paths": self.paths}
        (assets / name).write_text(json.dumps(data, separators=(",", ":")), encoding="utf8")


phone = Mesh()


def rounded(x, y, w, h, r):
    corners = [(w/2-r, h/2-r, 0), (-w/2+r, h/2-r, 90),
               (-w/2+r, -h/2+r, 180), (w/2-r, -h/2+r, 270)]
    return [(x+cx+r*math.cos(math.radians(a+i*22.5)), y+cy+r*math.sin(math.radians(a+i*22.5)))
            for cx, cy, a in corners for i in range(5)]


def ring(x, y, r):
    return [(x+r*math.cos(i*math.tau/24), y+r*math.sin(i*math.tau/24)) for i in range(24)]


def face(points, z, fill, line, closed=True):
    phone.path([(x,y,z) for x,y in points], fill, line, closed)


def shell(points, base, top, fill, line):
    face(points, base, 20, 95)
    for a,b in zip(points, points[1:]+points[:1]):
        phone.path([(*a,base),(*b,base),(*b,top),(*a,top)], max(20,fill-18), 0)
    face(points, top, fill, line)


def bezel(x,y,w,h,r,z,fill=0,edge=165):
    face(rounded(x,y,w,h,r),z,fill,edge)


def line(points,z,shade=130):
    face(points,z,-1,shade,False)


# Machined midframe, recessed tray, fastener seats and connector opening.
shell(rounded(0,0,.35,.552,.035),0,.016,54,224)
bezel(0,0,.325,.526,.028,.016,7,105)
bezel(0,.033,.275,.328,.015,.016,16,72)
for x in (-.147,.147):
    for y in (-.237,.235):
        face(ring(x,y,.009),.017,36,160)
        line([(x-.004,y),(x+.004,y)],.017,145)
bezel(0,.257,.059,.008,.003,.017,0,125)
for x in (-.112,-.093,-.074,.074,.093,.112):
    face(ring(x,.255,.003),.017,0,120)

# Stepped PCB with clipped corners, shield cans, traces and gold contacts.
phone.part=1
pcb=[(-.142,-.222),(-.128,-.239),(.131,-.239),(.146,-.223),(.146,-.089),
     (.117,-.089),(.117,.193),(.093,.205),(.078,.195),(.078,-.103),(-.143,-.103)]
shell(pcb,.018,.023,39,210)
for x,y,w,h in [(.044,-.179,.105,.080),(.102,-.12,.053,.03),(-.030,-.129,.070,.032)]:
    bezel(x,y,w,h,.005,.024,64,172)
for i in range(4):
    y=-.201+i*.010
    line([(-.125,y),(-.078,y),(-.068,y+.012),(-.028,y+.012)],.025,125)
for i in range(6):
    y=.045+i*.013
    bezel(.099,y,.013,.006,.002,.024,122,0)

# Two independent glass lens stacks in one machined camera carrier.
phone.part=2
shell(rounded(-.087,-.185,.090,.149,.023),.024,.034,37,190)
for y in (-.219,-.153):
    for r,fill,edge in [(.028,86,227),(.022,13,150),(.014,55,108),(.007,5,172)]:
        face(ring(-.087,y,r),.035,fill,edge)
    line([(-.098,y-.007),(-.094,y-.012),(-.088,y-.014)],.036,241)

# Wrapped cell, folded perimeter, flex tail and polarity marks.
phone.part=3
shell(rounded(-.017,.065,.202,.277,.012),.023,.041,57,211)
bezel(-.017,.065,.184,.259,.009,.041,44,104)
face([(.045,-.071),(.045,-.092),(.059,-.101),(.084,-.101),(.084,-.085),(.068,-.085),(.062,-.071)],.04,95,170)
for i in range(3):
    line([(-.094,.153+.009*i),(.035-i*.014,.153+.009*i)],.041,115)
line([(-.094,-.041),(-.071,-.041)],.041,214)
line([(-.0825,-.052),(-.0825,-.03)],.041,214)
line([(.035,-.041),(.053,-.041)],.041,188)

# Cover glass, perimeter seal, acoustic slit and punch-hole camera.
phone.part=4
shell(rounded(0,0,.34,.542,.033),.047,.054,43,233)
bezel(0,0,.319,.520,.026,.054,13,132)
bezel(0,-.254,.039,.004,.002,.055,85,0)
face(ring(0,-.234,.006),.055,3,155)
line([(-.146,-.168),(-.146,-.213),(-.143,-.228)],.055,86)
bezel(0,.24,.057,.004,.002,.055,110,0)
phone.write("handset.json")


def fish_from_obj(archive):
    mesh=Mesh()
    coords=[]
    with ZipFile(archive) as z:
        obj=next(n for n in z.namelist() if n.endswith("/OBJ/Fish3.obj"))
        lines=z.read(obj).decode().splitlines()
    for l in lines:
        v=l.split()
        if not v:
            continue
        if v[0]=="v":
            x,y,z=map(float,v[1:4])
            coords.append(((z+.707)*.076,-y*.076,x*.076))
        elif v[0]=="usemtl":
            material={"Body":133,"Stripes":220,"Outline":47}[v[1]]
        elif v[0]=="f":
            points=[coords[int(i.split("/")[0])-1] for i in v[1:]]
            a,b,c=points[:3]
            u=[bi-ai for ai,bi in zip(a,b)]
            w=[ci-ai for ai,ci in zip(a,c)]
            n=[u[1]*w[2]-u[2]*w[1],u[2]*w[0]-u[0]*w[2],u[0]*w[1]-u[1]*w[0]]
            length=math.hypot(*n) or 1
            # Fixed soft light exposes facets without drawing triangle edges.
            shade=.78+.21*sum(a*b for a,b in zip(n,(-.28,-.5,.82)))/length
            mesh.path(points,int(material*shade),0)
    for side in (-1,1):
        for radius,depth,light in [(.014,.045,198),(.010,.047,21),(.003,.049,241)]:
            ex=.217-(.003 if radius<.005 else 0)
            ey=-.027-(.003 if radius<.005 else 0)
            mesh.path([(x,y,side*depth) for x,y in ring(ex,ey,radius)], light,0)
    mesh.write("reef-fish.json")


if __name__=="__main__":
    fish_from_obj(sys.argv[1])
