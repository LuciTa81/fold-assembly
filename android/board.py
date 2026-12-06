"""Generate the offline 16:9 target and verify its marker order and pose at oblique angles."""
import base64
import sys
from pathlib import Path
import cv2
import numpy as np

dictionary = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_4X4_50)
board = np.full((900, 1600), 54, np.uint8)
centres = [(248, 204), (1352, 204), (1352, 696), (248, 696)]
for marker_id, (x, y) in enumerate(centres):
    board[y-132:y+132, x-132:x+132] = 255
    board[y-96:y+96, x-96:x+96] = cv2.aruco.generateImageMarker(dictionary, marker_id, 192)
cv2.line(board, (780, 450), (820, 450), 180, 3)
cv2.line(board, (800, 430), (800, 470), 180, 3)

def world(points):
    xy = (np.asarray(points, np.float64) - (800, 450)) / 1600.
    return np.column_stack((xy, np.zeros(len(xy))))

def validate():
    detector = cv2.aruco.ArucoDetector(dictionary)
    camera = np.array([[590., 0, 320], [0, 590., 240], [0, 0, 1.]])
    quad = np.float32([[0,0],[1600,0],[1600,900],[0,900]])
    for r, t in [([0.,0.,0.],[0.,0.,1.25]), ([.2,-.42,.11],[.08,-.07,1.42]),
                 ([-.32,.22,-.1],[-.06,.03,1.6])]:
        expected, _ = cv2.projectPoints(world(quad), np.array(r), np.array(t), camera, None)
        transform = cv2.getPerspectiveTransform(quad, expected.reshape(-1,2).astype('float32'))
        frame = cv2.warpPerspective(board, transform, (640,480), borderValue=95)
        corners, ids, _ = detector.detectMarkers(frame)
        assert ids is not None and set(ids.flat) == set(range(4))
        obj = np.vstack([world(np.array(centres[i]) + [[-96,-96],[96,-96],[96,96],[-96,96]]) for i in ids.flat])
        ok, rv, tv = cv2.solvePnP(obj, np.vstack(corners).reshape(-1,2), camera, None)
        found, _ = cv2.projectPoints(np.zeros((1,3)), rv, tv, camera, None)
        centre, _ = cv2.projectPoints(np.zeros((1,3)), np.array(r), np.array(t), camera, None)
        err = np.linalg.norm(found-centre)
        assert ok and tv[2,0]>0 and err < 2 and np.linalg.norm(rv.ravel()-r) < .07
        print(f"four tags, centre error {err:.2f}px")
    assert detector.detectMarkers(np.full_like(frame,90))[1] is None

if __name__ == '__main__':
    validate()
    image = base64.b64encode(cv2.imencode('.png', board)[1]).decode()
    html = '''<!doctype html><html lang="ko"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>조립 AR · 마커 보드</title><style>*{box-sizing:border-box}html,body{margin:0;background:#363636;height:100%;overflow:hidden}img{width:100%;height:100%;object-fit:contain;display:block;image-rendering:pixelated}</style><img alt="모니터 추적용 네 개의 마커와 중앙 정렬 십자. 클릭하면 전체 화면" src="data:image/png;base64,IMAGE"><script>document.body.onclick=()=>{if(!document.fullscreenElement)document.documentElement.requestFullscreen?.().catch(()=>{});};</script></html>'''
    Path(sys.argv[1]).write_text(html.replace('IMAGE', image), encoding='utf-8')
