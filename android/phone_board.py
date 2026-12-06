"""Generate the square Fold display target. Coordinates are fractions of its fitted width."""
from pathlib import Path
import cv2
import numpy as np

centres = [(160, 160), (840, 160), (840, 840), (160, 840)]
dictionary = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_4X4_250)
scenes = ['assembled', 'exploded', 'battery', 'section']
scene_banks = dict(zip(scenes, range(1,5)))
scene_banks.update(zip(['step1','step2','step3','step4','step5','fish'], [14,16,17,18,19,21]))
scene_banks.update(zip(['arm1','arm2','arm3','arm4','arm5','arm_open','mosi'], [25,30,31,32,33,35,36]))
scene_banks.update(phoenix=38,eagle=39,tokyo=37)
arm_scenes=['arm1','arm2','arm3','arm4','arm5','arm_open']
def make_board(scene):
    board = np.full((1000, 1000), 40, np.uint8)
    for marker_id, (x, y) in enumerate(centres, 4 * scene_banks[scene]):
        board[y-132:y+132, x-132:x+132] = 255
        # Break the outer white square's contour so it is not grouped with the tag.
        start, end = (y+129,y+168) if y<500 else (y-167,y-128)
        board[start:end, x-50:x+52] = 255
        board[y-102:y+102, x-102:x+102] = cv2.aruco.generateImageMarker(dictionary, marker_id, 204)
    if scene in arm_scenes or scene=='step1':
        start=48 if scene=='step1' else 224+4*arm_scenes.index(scene)
        for i,(x,y) in enumerate([(135,380),(865,380),(865,620),(135,620)]):
            board[y-95:y+95,x-95:x+95]=255
            board[y-71:y+71,x-71:x+71]=cv2.aruco.generateImageMarker(dictionary,start+i,142)
    return board

if __name__ == '__main__':
    root = Path(__file__).parent / 'remote/src/main/res/drawable-nodpi'
    root.mkdir(parents=True, exist_ok=True)
    for scene in scene_banks:
        assert cv2.imwrite(str(root / ('board_'+scene+'.png')), make_board(scene))
    strip = np.full((132, 132 * 18), 255, np.uint8)
    for i in range(18):
        strip[15:117, i*132+15:i*132+117] = cv2.aruco.generateImageMarker(dictionary, 20+i, 102)
    assert cv2.imwrite(str(root / 'control_markers.png'), strip)
    inspection = np.full((132*6,132*10),255,np.uint8)
    for i in range(60):
        x=(i%10)*132+15; y=(i//10)*132+15
        inspection[y:y+102,x:x+102]=cv2.aruco.generateImageMarker(dictionary,164+i,102)
    assert cv2.imwrite(str(root/'inspection_markers.png'),inspection)
