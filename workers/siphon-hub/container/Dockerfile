# Siphon relay for Cloudflare Containers.
# Build context is the repo root (see cloudflare.config.ts), so this installs the repo's own
# siphon package: yt-dlp, and Debian's Chromium for pages that only a browser
# can resolve (Chromium is freely redistributable, unlike Google Chrome, so this image can be public),
# and curl_cffi so yt-dlp can impersonate a browser (some sites need it).
FROM python:3.12-slim-bookworm

RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates tini chromium fonts-liberation \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY pyproject.toml README.md LICENSE ./
COPY src ./src
COPY extension/host/siphon_host.py ./extension/host/siphon_host.py
RUN pip install --no-cache-dir ".[impersonate]" \
 && useradd --create-home --uid 10001 siphon

COPY workers/siphon-hub/container/relay_main.py /app/relay_main.py

USER siphon
# FFmpeg is the LGPL build (Debian's own is built with GPL parts); deno runs the puzzles some players set.
# Both are checksummed downloads, no root.
RUN HOME=/home/siphon siphon setup ffmpeg deno
ENV PATH=/home/siphon/.local/share/siphon/bin:$PATH
# It has to work, and to be the one without GPL parts.
RUN ffprobe -version > /dev/null && ffmpeg -version | grep -q -- --enable-version3 && ! ffmpeg -version | grep -qE -- "--enable-(gpl|nonfree)"
ENV HOME=/home/siphon \
    PYTHONUNBUFFERED=1 \
    SIPHON_RELAY_PORT=8080 \
    SIPHON_RELAY_KIND=container \
    SIPHON_RELAY_HOST=cloud \
    SIPHON_CHROME=/usr/bin/chromium \
    SIPHON_CHROME_FLAGS="--no-sandbox --disable-dev-shm-usage"
EXPOSE 8080
ENTRYPOINT ["/usr/bin/tini", "--"]
CMD ["python", "/app/relay_main.py"]
