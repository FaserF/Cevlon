# Pinned to 3.14-slim (do not bump to 3.15): onnxruntime has no ARM64 PyPI wheels for Python 3.15+
FROM python:3.14-slim@sha256:03d49e06b761277805c529646a538515c22d7b1e2240fc62b704b0e027a2ae2e
RUN pip install --no-cache-dir --root-user-action=ignore onnxruntime 'tokenizers<1'
CMD ["python3", "/app/onnx_embed_service.py"]
