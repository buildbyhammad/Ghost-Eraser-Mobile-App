import hmac
import ipaddress
import json
import os
import re
import socket
import subprocess
import time
import uuid
from collections import defaultdict, deque
from pathlib import Path
from typing import Dict, List, Optional
from urllib.parse import urlparse

import cv2
import numpy as np
import onnxruntime as ort
from fastapi import BackgroundTasks, Depends, FastAPI, File, Form, Header, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse
from pydantic import BaseModel

API_KEY = os.environ.get("GHOSTERASER_API_KEY", "").strip()
MODEL_PATH = os.environ.get("LAMA_MODEL_PATH", "/app/models/lama_fp32.onnx")
WORKDIR = Path(os.environ.get("GHOSTERASER_WORKDIR", "/tmp/ghosteraser_jobs")).resolve()
WORKDIR.mkdir(parents=True, exist_ok=True)

MAX_UPLOAD_BYTES = 150 * 1024 * 1024
RATE_LIMIT_PER_MIN = 30
JOB_ID_PATTERN = re.compile(r"^[0-9a-f]{32}$")

app = FastAPI(title="GhostEraser Neural Backend (Modal GPU)", version="2.1.0")
JOBS: Dict[str, dict] = {}
RATE_BUCKETS: Dict[str, deque] = defaultdict(deque)


class LamaInpainter:
    def __init__(self, model_path: str):
        self.session: Optional[ort.InferenceSession] = None
        self.provider_label = "OpenCV Fallback"
        if os.path.exists(model_path):
            providers = []
            available = ort.get_available_providers()
            if "CUDAExecutionProvider" in available:
                providers.append("CUDAExecutionProvider")
            providers.append("CPUExecutionProvider")
            self.session = ort.InferenceSession(model_path, providers=providers)
            active = self.session.get_providers()[0]
            self.provider_label = "LaMa ONNX (CUDA GPU)" if "CUDA" in active else "LaMa ONNX (CPU)"

    def inpaint_frame(self, frame_bgr: np.ndarray, mask_u8: np.ndarray) -> np.ndarray:
        if self.session is None:
            return cv2.inpaint(frame_bgr, mask_u8, 5, cv2.INPAINT_TELEA)
        h, w = frame_bgr.shape[:2]
        ys, xs = np.where(mask_u8 > 127)
        if len(xs) == 0:
            return frame_bgr
        pad = 96
        x1 = max(0, int(xs.min()) - pad)
        y1 = max(0, int(ys.min()) - pad)
        x2 = min(w, int(xs.max()) + pad)
        y2 = min(h, int(ys.max()) + pad)
        crop_bgr = frame_bgr[y1:y2, x1:x2]
        crop_mask = mask_u8[y1:y2, x1:x2]
        ch, cw = crop_bgr.shape[:2]
        img_512 = cv2.resize(cv2.cvtColor(crop_bgr, cv2.COLOR_BGR2RGB), (512, 512), interpolation=cv2.INTER_AREA)
        msk_512 = cv2.resize(crop_mask, (512, 512), interpolation=cv2.INTER_NEAREST)
        img_in = (img_512.astype(np.float32) / 255.0).transpose(2, 0, 1)[None, ...]
        msk_in = (msk_512 > 127).astype(np.float32)[None, None, ...]
        outputs = self.session.run(None, {"image": img_in, "mask": msk_in})
        pred = outputs[0][0].transpose(1, 2, 0)
        if pred.max() <= 1.5:
            pred = pred * 255.0
        pred_u8 = np.clip(pred, 0, 255).astype(np.uint8)
        pred_bgr = cv2.resize(cv2.cvtColor(pred_u8, cv2.COLOR_RGB2BGR), (cw, ch), interpolation=cv2.INTER_LINEAR)
        soft_mask = cv2.GaussianBlur(crop_mask, (9, 9), 0).astype(np.float32)[..., None] / 255.0
        blended = (pred_bgr.astype(np.float32) * soft_mask + crop_bgr.astype(np.float32) * (1.0 - soft_mask)).astype(np.uint8)
        out = frame_bgr.copy()
        out[y1:y2, x1:x2] = blended
        return out


INPAINTER = LamaInpainter(MODEL_PATH)


def verify_security(request: Request, x_api_key: Optional[str] = Header(default=None)):
    client_ip = request.client.host if request.client else "unknown"
    now = time.time()
    bucket = RATE_BUCKETS[client_ip]
    while bucket and now - bucket[0] > 60.0:
        bucket.popleft()
    if len(bucket) >= RATE_LIMIT_PER_MIN:
        raise HTTPException(status_code=429, detail="Rate limit exceeded")
    bucket.append(now)
    if API_KEY:
        if not x_api_key or not hmac.compare_digest(x_api_key.strip(), API_KEY):
            raise HTTPException(status_code=401, detail="Invalid or missing API key")


def validate_public_http_url(raw_url: str) -> str:
    parsed = urlparse(raw_url.strip())
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        raise HTTPException(status_code=400, detail="Only public http/https URLs are allowed")
    hostname = parsed.hostname.lower()
    if hostname in ("localhost", "127.0.0.1", "::1", "0.0.0.0"):
        raise HTTPException(status_code=400, detail="Private hostnames are not allowed")
    try:
        infos = socket.getaddrinfo(hostname, parsed.port or (443 if parsed.scheme == "https" else 80))
    except socket.gaierror:
        raise HTTPException(status_code=400, detail="Unable to resolve host")
    for info in infos:
        ip_obj = ipaddress.ip_address(info[4][0])
        if ip_obj.is_private or ip_obj.is_loopback or ip_obj.is_link_local or ip_obj.is_multicast or ip_obj.is_reserved:
            raise HTTPException(status_code=400, detail="Target IP range is not permitted")
    return raw_url.strip()


def confined_job_file(prefix: str, job_id: str) -> Path:
    if not JOB_ID_PATTERN.fullmatch(job_id):
        raise HTTPException(status_code=400, detail="Invalid job identifier")
    target = (WORKDIR / f"{prefix}_{job_id}.mp4").resolve()
    if not str(target).startswith(str(WORKDIR) + os.sep):
        raise HTTPException(status_code=400, detail="Invalid path")
    return target


class ExtractRequest(BaseModel):
    url: str


@app.get("/health")
def health():
    return {"status": "ok", "gpu": INPAINTER.provider_label, "engine": "GhostEraser LaMa ONNX"}


@app.post("/api/extract", dependencies=[Depends(verify_security)])
def extract_media(req: ExtractRequest):
    safe_url = validate_public_http_url(req.url)
    cmd = ["yt-dlp", "--no-playlist", "-f", "best[ext=mp4]/best", "--dump-single-json", "--no-warnings", "--", safe_url]
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=45)
    if proc.returncode != 0 or not proc.stdout.strip():
        raise HTTPException(status_code=422, detail="Could not extract stream on server; use in-app IDM sniffer.")
    info = json.loads(proc.stdout)
    direct_url = info.get("url")
    if not direct_url:
        formats = info.get("formats") or []
        mp4s = [f for f in formats if f.get("url") and f.get("ext") == "mp4" and f.get("vcodec") != "none"]
        if mp4s:
            direct_url = mp4s[-1]["url"]
    if not direct_url:
        raise HTTPException(status_code=422, detail="No direct stream URL found")
    return {
        "title": info.get("title") or "Extracted Video",
        "media_url": direct_url,
        "headers": info.get("http_headers") or {},
        "ext": info.get("ext") or "mp4",
    }


def _run_erase_worker(job_id: str, in_path: Path, masks: List[dict], out_path: Path):
    raw_video = confined_job_file("raw", job_id)
    try:
        JOBS[job_id] = {"job_id": job_id, "status": "processing", "progress": 0.08, "stage": "Decoding frames..."}
        cap = cv2.VideoCapture(str(in_path))
        fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
        w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
        h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
        total = max(1, int(cap.get(cv2.CAP_PROP_FRAME_COUNT)))
        writer = cv2.VideoWriter(str(raw_video), cv2.VideoWriter_fourcc(*"mp4v"), fps, (w, h))
        idx = 0
        while True:
            ok, frame = cap.read()
            if not ok:
                break
            t_ms = (idx / fps) * 1000.0
            mask_img = None
            for m in masks:
                if float(m.get("start_ms", 0)) <= t_ms <= float(m.get("end_ms", 0)):
                    if mask_img is None:
                        mask_img = np.zeros((h, w), dtype=np.uint8)
                    x1 = max(0, int(float(m["x"]) * w))
                    y1 = max(0, int(float(m["y"]) * h))
                    x2 = min(w, int((float(m["x"]) + float(m["w"])) * w))
                    y2 = min(h, int((float(m["y"]) + float(m["h"])) * h))
                    cv2.rectangle(mask_img, (x1, y1), (x2, y2), 255, -1)
            if mask_img is not None:
                frame = INPAINTER.inpaint_frame(frame, mask_img)
            writer.write(frame)
            idx += 1
            if idx % 8 == 0 or idx == total:
                JOBS[job_id]["progress"] = round(0.08 + 0.80 * (idx / total), 2)
                JOBS[job_id]["stage"] = f"LaMa reconstructing {idx}/{total}..."
        cap.release()
        writer.release()
        JOBS[job_id]["progress"] = 0.91
        JOBS[job_id]["stage"] = "Encoding H.264 + audio..."
        subprocess.run(
            [
                "ffmpeg", "-y", "-i", str(raw_video), "-i", str(in_path),
                "-map", "0:v:0", "-map", "1:a?", "-c:v", "libx264", "-preset", "fast",
                "-crf", "20", "-pix_fmt", "yuv420p", "-c:a", "aac", "-movflags", "+faststart",
                str(out_path),
            ],
            check=True,
            capture_output=True,
        )
        JOBS[job_id] = {"job_id": job_id, "status": "done", "progress": 1.0, "stage": "Ready", "download_url": f"/api/jobs/{job_id}/result"}
    except Exception:
        JOBS[job_id] = {"job_id": job_id, "status": "error", "error": "Neural rendering failed"}
    finally:
        for temp in (raw_video, in_path):
            if temp.exists():
                temp.unlink(missing_ok=True)


@app.post("/api/erase", dependencies=[Depends(verify_security)])
async def erase_video(background_tasks: BackgroundTasks, video: UploadFile = File(...), masks_json: str = Form(...)):
    job_id = uuid.uuid4().hex
    in_path = confined_job_file("in", job_id)
    out_path = confined_job_file("out", job_id)
    total_written = 0
    with open(in_path, "wb") as handle:
        while True:
            chunk = await video.read(1024 * 1024)
            if not chunk:
                break
            total_written += len(chunk)
            if total_written > MAX_UPLOAD_BYTES:
                handle.close()
                in_path.unlink(missing_ok=True)
                raise HTTPException(status_code=413, detail="Video exceeds 150 MB limit")
            handle.write(chunk)
    try:
        masks = json.loads(masks_json)
        if not isinstance(masks, list) or len(masks) > 64:
            raise ValueError("Invalid masks payload")
    except Exception:
        in_path.unlink(missing_ok=True)
        raise HTTPException(status_code=400, detail="Invalid masks_json")
    JOBS[job_id] = {"job_id": job_id, "status": "processing", "progress": 0.04, "stage": "Queued..."}
    background_tasks.add_task(_run_erase_worker, job_id, in_path, masks, out_path)
    return JOBS[job_id]


@app.get("/api/jobs/{job_id}", dependencies=[Depends(verify_security)])
def job_status(job_id: str):
    if not JOB_ID_PATTERN.fullmatch(job_id) or job_id not in JOBS:
        raise HTTPException(status_code=404, detail="Job not found")
    return JOBS[job_id]


@app.get("/api/jobs/{job_id}/result", dependencies=[Depends(verify_security)])
def job_result(job_id: str):
    out_path = confined_job_file("out", job_id)
    if not out_path.exists():
        raise HTTPException(status_code=404, detail="Rendered file not ready")
    return FileResponse(str(out_path), media_type="video/mp4", filename=f"ghosteraser_{job_id}.mp4")
