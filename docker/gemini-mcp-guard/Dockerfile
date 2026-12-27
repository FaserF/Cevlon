FROM python:3.14-slim

WORKDIR /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app.py domain_router.py denylist.yaml domains.yaml ./

USER 65534:65534
EXPOSE 3009

CMD ["python", "-m", "aiohttp.web", "-H", "0.0.0.0", "-P", "3009", "app:create_app"]
