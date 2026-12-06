"""Run in Blender. Bake CAD kinematics or a licensed animated GLB for the glasses."""
from pathlib import Path
import math
import struct
import sys
import xml.etree.ElementTree as ET
import bpy
import numpy as np
from mathutils import Matrix, Vector, Euler

assets=Path(__file__).resolve().parent/'glass/src/main/assets'
scene=bpy.context.scene
graph=bpy.context.evaluated_depsgraph_get()


def vec(text):
    return tuple(map(float,text.split()))


def origin(element):
    if element is None:
        return Matrix.Identity(4)
    return Matrix.Translation(vec(element.get('xyz','0 0 0'))) @ Euler(vec(element.get('rpy','0 0 0'))).to_matrix().to_4x4()


def simplify(obj,budget):
    obj.data.calc_loop_triangles()
    if len(obj.data.loop_triangles)>budget:
        mod=obj.modifiers.new('Display mesh','DECIMATE')
        mod.ratio=budget/len(obj.data.loop_triangles)
        # Simplify in the rest mesh before skinning, preserving the source weights and UVs.
        bpy.context.view_layer.objects.active=obj
        bpy.ops.object.modifier_move_to_index(modifier=mod.name,index=0)
        bpy.ops.object.modifier_apply(modifier=mod.name)
    obj.data.calc_loop_triangles()


def arm_inputs(folder):
    root=ET.parse(folder/'arm.urdf')
    joints={j.find('child').get('link'):j for j in root.findall('joint')}
    objects=[]
    for group_idx,link in enumerate(root.findall('link')):
        visual=link.find('visual')
        if visual is None:continue
        name=link.get('name')
        asset=visual.find('geometry/mesh')
        if asset is None:continue
        bpy.ops.wm.stl_import(filepath=str(folder/Path(asset.get('filename')).name))
        obj=bpy.context.selected_objects[0]
        obj.name=name
        part={'link1':0,'link2':1,'link3':2,'link4':3}.get(name,4)
        simplify(obj,650 if name.startswith('gripper') else 1250)
        objects.append((obj,part))

    # Upright stance. The last group closes its two prismatic jaws, then the elbow lifts.
    def pose(phase):
        beat=.5-.5*math.cos(phase*math.tau)
        grip=max(0,min(1,(beat-.15)/.43))
        lift=max(0,min(1,(beat-.58)/.42))
        q={'joint1':-.55+.17*lift, 'joint2':-.24-.08*lift,
           'joint3':-.57-.13*lift,'joint4':.72+.09*lift,
           'gripper_left_joint':.002-.009*grip,'gripper_right_joint':.002-.009*grip}
        transforms={'world':Matrix.Identity(4)}
        for obj,_ in objects:
            j=joints[obj.name];joint=j.get('name')
            mat=transforms[j.find('parent').get('link')] @ origin(j.find('origin'))
            if joint in q:
                axis=Vector(vec(j.find('axis').get('xyz')))
                mat=mat @ (Matrix.Translation(axis*q[joint]) if j.get('type')=='prismatic' else Matrix.Rotation(q[joint],4,axis))
            transforms[obj.name]=mat
            vis=root.find("link[@name='%s']/visual"%obj.name)
            obj.matrix_world=mat @ origin(vis.find('origin')) @ Matrix.Scale(.001,4)
        bpy.context.view_layer.update()
    return objects,pose,4.8


def whale_inputs(path):
    bpy.ops.import_scene.gltf(filepath=str(path))
    # The importer also generates an icosphere as a bone control. Only the skinned
    # source meshes represent this animal.
    objs=[o for o in scene.objects if o.type=='MESH' and any(m.type=='ARMATURE' for m in o.modifiers)]
    assert len(objs)==3,'Expected three skinned meshes from Mosi Model 99A'
    total=sum(len(o.data.polygons) for o in objs)
    for obj in objs:
        simplify(obj,max(32,round(3400*len(obj.data.polygons)/total)))
    actions=[o.animation_data.action for o in scene.objects if o.animation_data and o.animation_data.action]
    tracks=[strip for o in scene.objects if o.animation_data for track in o.animation_data.nla_tracks if not track.mute for strip in track.strips]
    spans=[tuple(a.frame_range) for a in actions]+[(s.frame_start,s.frame_end) for s in tracks]
    assert spans,'The animated Model 99A is required'
    a=min(s[0] for s in spans); b=max(s[1] for s in spans)
    def pose(phase):
        f=a+(b-a)*phase
        scene.frame_set(math.floor(f),subframe=f%1)
    return [(o,0) for o in objs],pose,(b-a)*scene.render.fps_base/scene.render.fps


def add_arm_pedestal(frames, faces, uv, groups):
    # The top is flush with link1; the feet reach the marker plane at scale 1.45.
    vertices=[]
    cx=-.055*2.45
    def rings(profiles):
        previous=None
        for ring in profiles:
            first=len(uv)+len(vertices); vertices.extend(ring); n=len(ring)
            if previous is None:
                faces.extend((first,first+i+1,first+i) for i in range(1,n-1))
            else:
                for i in range(n):
                    j=(i+1)%n
                    faces.extend(((previous+i,previous+j,first+j),(previous+i,first+j,first+i)))
            previous=first
        faces.extend((first,first+i,first+i+1) for i in range(1,n-1))
    def rim(w,h,z):
        b=.014
        return [(cx+x,y,z) for x,y in [(-w+b,-h),(w-b,-h),(w,-h+b),(w,h-b),(w-b,h),(-w+b,h),(-w,h-b),(-w,-h+b)]]
    rings([rim(.115,.077,-.10/1.45),rim(.122,.082,-.059),rim(.122,.082,-.037),
           rim(.115,.076,-.031),rim(.104,.067,-.031),rim(.104,.067,-.006),rim(.099,.062,0)])
    for x in (-.080,.080):
        for y in (-.047,.047):
            rings([[(cx+x+r*math.cos(i*math.tau/8),y+r*math.sin(i*math.tau/8),z)
                    for i in range(8)] for r,z in [(.006,0),(.005,.003)]])
    uv.extend([(0,0)]*len(vertices)); groups.extend([0]*len(vertices))
    return np.concatenate([frames,np.broadcast_to(vertices,(len(frames),len(vertices),3))],axis=1)


def extract(objects,pose,duration,name,frame_count):
    pose(0)
    faces=[]; uv=[]; groups=[]; shapes=[]; object_indices=[]
    for obj,group in objects:
        mesh=obj.data;mesh.calc_loop_triangles()
        uv_layer=mesh.uv_layers.active if name=='mosi' else None
        lookup={};local=[]
        for tri in mesh.loop_triangles:
            ids=[]
            for vi,li in zip(tri.vertices,tri.loops):
                tex=tuple(round(x,6) for x in uv_layer.data[li].uv) if uv_layer else (0,0)
                key=(vi,*tex)
                if key not in lookup:
                    lookup[key]=len(uv);local.append(vi);uv.append(tex);groups.append(group)
                ids.append(lookup[key])
            faces.append(ids)
        object_indices.append((obj,np.array(local)))
    for frame in range(frame_count):
        pose(frame/frame_count)
        sample=[]
        for obj,indices in object_indices:
            ev=obj.evaluated_get(graph)
            mesh=ev.to_mesh()
            try:
                xyz=np.empty(len(mesh.vertices)*3,np.float32)
                mesh.vertices.foreach_get('co',xyz)
                mat=np.array(ev.matrix_world)
                sample.append(xyz.reshape(-1,3)[indices] @ mat[:3,:3].T+mat[:3,3])
            finally:ev.to_mesh_clear()
        shapes.append(np.concatenate(sample))
    frames=np.asarray(shapes)
    if name=='robot':
        frames[:,:,0]-=.055
        frames[:,:,2]-=frames[0,:,2].min()
        frames*=2.45
        frames=add_arm_pedestal(frames,faces,uv,groups)
    else:
        axis_map(frames)
    faces=np.array(faces)
    assert len(uv)<32767 and np.isfinite(frames).all()
    assert np.abs(frames[0]-frames[frame_count//2]).max()>.0005,'Source clip produced no motion'
    with (assets/(name+'.rkm')).open('wb') as output:
        output.write(b'RKM1'+struct.pack('>iiif',len(uv),len(faces),frame_count,duration))
        output.write(np.asarray(groups,'u1').tobytes())
        output.write(np.asarray(uv,'>f4').tobytes())
        output.write(faces.astype('>i2').tobytes())
        output.write(frames.astype('>f4').tobytes())
    print(name,'vertices',len(uv),'triangles',len(faces),'frames',frame_count,'seconds',duration,
          'bounds',np.round(frames[0].min(0),3),np.round(frames[0].max(0),3))


def axis_map(frames):
    # Blender world is Z up. Fit the animal along X and roll it slightly to reveal its spotted back.
    xyz=frames[0]; extent=np.ptp(xyz,axis=0)
    length=int(np.argmax(extent))
    horizontal=next(i for i in range(3) if i!=length and i!=2) if length!=2 else 0
    up=next(i for i in range(3) if i not in (length,horizontal))
    centered=frames-(xyz.min(0)+xyz.max(0))*.5
    nose_axis=centered[0,:,length]
    # The broad, flat snout has greater width near its end than the flukes of the tail.
    span=extent[length]
    def width(mask):return np.ptp(centered[0,mask,horizontal]) if mask.any() else 0
    sign=1 if width(nose_axis>.34*span)>width(nose_axis<-.34*span) else -1
    forward=centered[:,:,length]*sign
    lateral=centered[:,:,horizontal]; dorsal=centered[:,:,up]
    roll=.46
    frames[:]=np.stack((forward,-dorsal*math.cos(roll)+lateral*math.sin(roll),
                        dorsal*math.sin(roll)+lateral*math.cos(roll)),axis=2)*(.71/span)


if __name__=='__main__':
    mode,source=sys.argv[sys.argv.index('--')+1:]
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene=bpy.context.scene;graph=bpy.context.evaluated_depsgraph_get()
    parts,pose,duration=(arm_inputs if mode=='robot' else whale_inputs)(Path(source).resolve())
    extract(parts,pose,duration,mode,24 if mode=='robot' else 32)
