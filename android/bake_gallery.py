"""blender -b --python-exit-code 1 --python bake_gallery.py -- path/to/GLBs [phoenix|eagle|tokyo]"""
import hashlib
import json
import math
from pathlib import Path
import struct
import sys
import zlib

import bpy
import numpy as np


ASSETS = Path(__file__).resolve().parent / "glass/src/main/assets"
MODELS = {
    "phoenix": ("phoenix_bird.glb", "Take 001", 96),
    "eagle": ("eagle_-_stylized_3d_model.glb", "EagleALL_GlideLoop", 24),
    "tokyo": ("sketchfab_3d_editor_challenge_littlest_tokyo.glb", "Take 001", 60),
}


def glb(path):
    raw = path.read_bytes()
    size = struct.unpack_from("<I", raw, 12)[0]
    return json.loads(raw[20:20 + size]), memoryview(raw)[28 + size:], hashlib.sha256(raw).hexdigest()


def grey_texture(image, size):
    image.scale(size, size)
    rgba = np.empty(size * size * 4, np.float32)
    image.pixels.foreach_get(rgba)
    rgba = rgba.reshape(size, size, 4)[::-1]
    # Blender supplies scene-linear RGB. Retain the feather alpha and expand luminance
    # into the useful green range of the waveguide.
    light = np.maximum(0, rgba[:, :, :3] @ [0.2126, 0.7152, 0.0722])
    srgb = np.clip(1.055 * light ** (1 / 2.4) - .055, 0, 1)
    visible = rgba[:, :, 3] > .5
    low, high = np.percentile(srgb[visible], [8, 98])
    value = 56 + 199 * np.clip((srgb - low) / max(high - low, .05), 0, 1) ** .80
    alpha = rgba[:, :, 3] * 255
    return np.stack((value, alpha), axis=2).round().astype("u1")


def save_png(path, pixels):
    height, width, _ = pixels.shape
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    rows = b"".join(b"\x00" + row.tobytes() for row in pixels)
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 4, 0, 0, 0))
                     + chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b""))


def bird(key, clip, count):
    scene = bpy.context.scene
    rig, = [o for o in scene.objects if o.type == "ARMATURE" and o.animation_data]
    ad = rig.animation_data
    strip, = [s for track in ad.nla_tracks for s in track.strips if s.action.name == clip]
    ad.action = strip.action
    ad.action_slot = strip.action_slot
    start, end = ad.action.frame_range
    duration = (end - start) * scene.render.fps_base / scene.render.fps

    pieces = sorted((o for o in scene.objects if o.type == "MESH" and o.find_armature() == rig),
                    key=lambda o: o.data.materials[0].name)
    texture_ids = [0, 2] if key == "phoenix" else [0]
    assert len(pieces) == len(texture_ids)
    atlas = np.concatenate([grey_texture(bpy.data.images[f"Image_{i}"], 512) for i in texture_ids], axis=1)
    uv, faces, parts = [], [], []
    for slot, obj in enumerate(pieces):
        mesh = obj.data
        mesh.calc_loop_triangles()
        layer = mesh.uv_layers.active
        lookup, local = {}, []
        for tri in mesh.loop_triangles:
            face = []
            for vi, li in zip(tri.vertices, tri.loops):
                u, v = layer.data[li].uv
                entry = (vi, round(u, 6), round(v, 6))
                if entry not in lookup:
                    lookup[entry] = len(uv)
                    local.append(vi)
                    uv.append(((slot + np.clip(u, 0, 1)) / len(pieces), 1 - np.clip(v, 0, 1)))
                face.append(lookup[entry])
            faces.append(face)
        parts.append((obj, np.asarray(local)))
    poses = sample_poses(parts, start, end, count)
    return poses, np.asarray(faces), np.asarray(uv), np.ones(len(uv)), duration, atlas


def sample_poses(parts, start, end, count):
    scene = bpy.context.scene
    graph = bpy.context.evaluated_depsgraph_get()
    poses = []
    for sample in range(count):
        frame = start + (end - start) * sample / count
        scene.frame_set(math.floor(frame), subframe=frame % 1)
        positions = []
        for obj, indices in parts:
            evaluated = obj.evaluated_get(graph)
            mesh = evaluated.to_mesh()
            try:
                xyz = np.empty(3 * len(mesh.vertices), np.float32)
                mesh.vertices.foreach_get("co", xyz)
                mat = np.asarray(evaluated.matrix_world)
                positions.append(xyz.reshape(-1, 3)[indices] @ mat[:3, :3].T + mat[:3, 3])
            finally:
                evaluated.to_mesh_clear()
        poses.append(np.concatenate(positions))
    return np.asarray(poses)


def tokyo(doc, clip, count):
    # The city has rigid animated nodes as well as one skin. Collapse the rest mesh
    # once, before deformation, to keep indices and texture seams stable throughout the loop.
    scene = bpy.context.scene
    start, end = bpy.data.actions[clip].frame_range
    duration = (end-start)*scene.render.fps_base/scene.render.fps
    size = 768
    tiles = [grey_texture(bpy.data.images[f"Image_{i}"], size) for i in range(3)]
    solid = np.full((size, 4, 2), [72, 155], dtype="u1")
    atlas = np.concatenate(tiles+[solid], axis=1)
    mats = {m["name"]: m for m in doc["materials"]}
    parts, faces, uv = [], [], []
    for obj in scene.objects:
        if obj.type != "MESH" or not obj.material_slots:  # Skip the importer's bone display shape.
            continue
        mat = mats[obj.material_slots[0].name]
        pbr = mat["pbrMetallicRoughness"]
        if pbr.get("baseColorFactor", [1,1,1,1])[3] < .10:
            continue
        if len(obj.data.polygons) > 80:
            bpy.context.view_layer.objects.active = obj
            if obj.data.users > 1:
                obj.data = obj.data.copy()
            mod = obj.modifiers.new("Display LOD", "DECIMATE")
            mod.ratio = max(.075, min(1., 40 / len(obj.data.polygons)))
            mod.use_collapse_triangulate = True
            bpy.ops.object.modifier_move_to_index(modifier=mod.name,index=0)
            bpy.ops.object.modifier_apply(modifier=mod.name)
        mesh = obj.data
        mesh.calc_loop_triangles()
        tex = pbr.get("baseColorTexture")
        slot = doc["textures"][tex["index"]]["source"] if tex else None
        layer = mesh.uv_layers.active
        lookup, indices = {}, []
        for tri in mesh.loop_triangles:
            face = []
            for vi, li in zip(tri.vertices,tri.loops):
                u,v = layer.data[li].uv if slot is not None else (0.,0.)
                entry = (vi, round(u,5), round(v,5))
                if entry not in lookup:
                    lookup[entry] = len(uv)
                    indices.append(vi)
                    if slot is None:
                        uv.append(((3*size+2)/atlas.shape[1],.5))
                    else:
                        uv.append(((slot*size+.5+np.clip(u,0,1)*(size-1))/atlas.shape[1],
                                   (.5+(1-np.clip(v,0,1))*(size-1))/size))
                face.append(lookup[entry])
            faces.append(face)
        parts.append((obj,np.asarray(indices,dtype=int)))
    poses = sample_poses(parts,start,end,count)
    return poses, np.asarray(faces), np.asarray(uv), np.ones(len(uv)), duration, atlas


def bake(key, directory):
    filename, clip, frame_count = MODELS[key]
    source = directory / filename
    doc, payload, digest = glb(source)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=str(source), loglevel=2)
    frames, faces, uv, base, duration, atlas = tokyo(doc, clip, frame_count) if key == "tokyo" else bird(key, clip, frame_count)
    yaw, pitch = {"phoenix": (-.63, .85), "eagle": (1.13, .53), "tokyo": (-.58, 0)}[key]
    x, y, z = np.moveaxis(frames, 2, 0)
    across = math.cos(yaw) * x - math.sin(yaw) * y
    forward = math.sin(yaw) * x + math.cos(yaw) * y
    frames = np.stack((across, -forward * math.cos(pitch) - z * math.sin(pitch),
                       -forward * math.sin(pitch) + z * math.cos(pitch)), axis=2)
    lo, hi = frames.min((0, 1)), frames.max((0, 1))
    frames = (frames - [(lo[0]+hi[0])/2, (lo[1]+hi[1])/2, lo[2]]) * (.73 / max(hi-lo))
    if key == "phoenix":
        # Centre the first open-wing silhouette on its flight anchor.
        frames = np.roll(frames, -6, axis=0)
        frames -= (frames[0].min(0)+frames[0].max(0))/2
    elif key == "eagle":
        frames[:, :, 2] -= np.median(frames[:, :, 2], axis=1)[:, None]
    else:
        frames[:, :, 2] += .035
    if clip:
        assert np.abs(frames - frames[0]).max() > .008, f"Inactive clip {clip}"
        # Take 001 contains identical wingbeat cycles. Retain one cycle at the
        # original sample interval only when every sample matches its repetition.
        for period in range(1, frame_count // 2 + 1):
            if frame_count % period == 0 and np.allclose(frames[period:], frames[:-period], atol=.00004, rtol=0):
                frames = frames[:period]
                duration *= period / frame_count
                break
    shades = []
    for pose in frames:
        a,b,c = pose[faces].transpose(1,0,2)
        normal = np.cross(b-a, c-a)
        vertex = np.zeros_like(pose)
        for indices in faces.T:
            np.add.at(vertex, indices, normal)
        vertex /= np.maximum(np.linalg.norm(vertex, axis=1, keepdims=True), 1e-12)
        light = abs(vertex @ [-.40, -.38, .83])
        shades.append((255 * base * (.69 + .31 * light)).round().clip(0,255))
    assert np.isfinite(frames).all() and len(uv) < 32768 and np.abs(frames).max() < 1 and faces.max() < len(uv)
    target = ASSETS / f"{key}.gmesh"
    with target.open("wb") as out:
        out.write(struct.pack(">4sIIIf", b"GMS1", len(uv), len(faces), len(frames), duration))
        out.write((uv.clip(0, 1) * 32767).round().astype(">i2").tobytes())
        out.write(faces.astype(">i2").tobytes())
        out.write((frames * 32767).round().astype(">i2").tobytes())
        out.write(np.asarray(shades, "u1").tobytes())
    save_png(ASSETS / f"{key}-green.png", atlas)
    print("BAKED", key, "SHA256", digest, "vertices", len(uv), "faces", len(faces), "poses", len(frames),
          "seconds", round(duration, 3), "bounds", frames.min((0,1)).round(3), frames.max((0,1)).round(3),
          "motion", round(abs(frames - frames[0]).max(), 4), flush=True)


if __name__ == "__main__":
    directory, *selected = sys.argv[sys.argv.index("--") + 1:]
    for key in selected or MODELS:
        bake(key, Path(directory).resolve())
