"""Extract the base-color UV atlas from DigitalLife3D's downloaded Model 99A GLB."""
from io import BytesIO
import json
from pathlib import Path
import struct
import sys
from PIL import Image, ImageOps

with Path(sys.argv[1]).open('rb') as stream:
    magic,version,_=struct.unpack('<4sII',stream.read(12))
    assert magic==b'glTF' and version==2
    length,_=struct.unpack('<II',stream.read(8))
    doc=json.loads(stream.read(length))
    stream.read(8)
    binary=stream.tell()
    tex=doc['materials'][0]['pbrMetallicRoughness']['baseColorTexture']['index']
    image=doc['images'][doc['textures'][tex]['source']]
    view=doc['bufferViews'][image['bufferView']]
    stream.seek(binary+view.get('byteOffset',0))
    source=Image.open(BytesIO(stream.read(view['byteLength'])))
source.thumbnail((1024,1024),Image.Resampling.LANCZOS)
atlas=ImageOps.autocontrast(source.convert('L'),cutoff=(1,1))
atlas.save(Path(__file__).parent/'glass/src/main/assets/mosi-skin.png',optimize=True)
