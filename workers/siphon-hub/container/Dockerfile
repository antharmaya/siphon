# Siphon relay for Cloudflare Containers.
# Build context is the repo root (see cloudflare.config.ts), so this installs the repo's own
# siphon package: yt-dlp, gallery-dl and ffmpeg. No browser and no TLS impersonation extras.
FROM python:3.12-slim-bookworm

RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg ca-certificates tini \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY pyproject.toml README.md LICENSE ./
COPY src ./src
COPY extension/host/siphon_host.py ./extension/host/siphon_host.py
RUN pip install --no-cache-dir . \
 && useradd --create-home --uid 10001 siphon

COPY workers/siphon-hub/container/relay_main.py /app/relay_main.py

USER siphon
ENV HOME=/home/siphon \
    PYTHONUNBUFFERED=1 \
    SIPHON_RELAY_PORT=8080 \
    SIPHON_RELAY_KIND=container
EXPOSE 8080
ENTRYPOINT ["/usr/bin/tini", "--"]
CMD ["python", "/app/relay_main.py"]
