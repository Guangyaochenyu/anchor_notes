#!/usr/bin/env python3
"""从录屏里找出笔记正在变化的那些帧。

用法: extract_frames.py 视频 输出目录 [x1 y1 x2 y2]
给了区域就只看那块：状态栏和 CPU 指示灯一直在动，会把真正的变化淹掉。
"""
import sys
import cv2
import os

video = sys.argv[1]
outdir = sys.argv[2]
crop = None
if len(sys.argv) >= 7:
    crop = tuple(int(x) for x in sys.argv[3:7])
os.makedirs(outdir, exist_ok=True)

cap = cv2.VideoCapture(video)
fps = cap.get(cv2.CAP_PROP_FPS) or 25.0
frames = []
prev = None
i = 0
while True:
    ok, frame = cap.read()
    if not ok:
        break
    if crop:
        x1, y1, x2, y2 = crop
        frame = frame[y1:y2, x1:x2]
    if prev is not None:
        frames.append((i, float(cv2.absdiff(frame, prev).mean())))
    prev = frame
    i += 1
cap.release()
print("frames", i, "fps", fps, "crop", crop)

top = sorted(frames, key=lambda x: -x[1])[:40]
clusters = []
for idx, score in sorted(top):
    placed = False
    for c in clusters:
        if any(abs(idx - j) <= 8 for j in c):
            c.append(idx)
            placed = True
            break
    if not placed:
        clusters.append([idx])

print("clusters", len(clusters))
for c in clusters[:6]:
    print("  range", min(c), max(c))

saved = []
for c in clusters[:6]:
    mid = c[len(c) // 2]
    for k in (mid - 3, mid - 1, mid + 1, mid + 3):
        if k < 0 or k >= i:
            continue
        if any(abs(k - s) < 2 for s in saved):
            continue
        saved.append(k)

cap = cv2.VideoCapture(video)
for k in sorted(saved):
    cap.set(cv2.CAP_PROP_POS_FRAMES, k)
    ok, frame = cap.read()
    if not ok:
        continue
    path = os.path.join(outdir, "f%05d.png" % k)
    cv2.imwrite(path, frame)
    print("saved", path)
cap.release()