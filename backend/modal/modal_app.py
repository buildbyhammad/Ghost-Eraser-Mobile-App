"""
GhostEraser Modal.com Serverless T4 GPU Deployment
--------------------------------------------------
Free $30/month GPU credits, permanent HTTPS URL, auto-scales to zero when idle.

Deploy once:
  1. pip install modal
  2. modal setup
  3. modal secret create ghosteraser-secret GHOSTERASER_API_KEY="your-strong-secret-key"
  4. modal deploy backend/modal/modal_app.py
"""

import modal

app = modal.App("ghosteraser-neural-backend")

image = (
    modal.Image.debian_slim(python_version="3.11")
    .apt_install("ffmpeg", "libgl1", "libglib2.0-0", "curl", "ca-certificates")
    .pip_install(
        "fastapi==0.115.8",
        "uvicorn[standard]==0.34.0",
        "python-multipart==0.0.20",
        "onnxruntime-gpu==1.20.1",
        "opencv-python-headless==4.11.0.86",
        "numpy==2.2.2",
        "yt-dlp>=2025.2.19",
        "pydantic==2.10.6",
    )
    .run_commands(
        "mkdir -p /app/models",
        "curl -fL https://huggingface.co/Carve/LaMa-ONNX/resolve/main/lama_fp32.onnx -o /app/models/lama_fp32.onnx",
    )
    .add_local_file("backend/modal/server_app.py", remote_path="/app/app.py")
)


@app.function(
    image=image,
    gpu="T4",
    timeout=600,
    scaledown_window=180,
    secrets=[modal.Secret.from_name("ghosteraser-secret")],
)
@modal.asgi_app()
def fastapi_app():
    import sys

    sys.path.insert(0, "/app")
    from app import app as ghosteraser_fastapi

    return ghosteraser_fastapi
