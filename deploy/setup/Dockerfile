# The setup helper for compose.yaml. Built locally by `docker compose up`; nothing runs on the host.
# Base image pinned by digest (multi-arch: amd64 and arm64), so every build gets the same uv and Python.
FROM ghcr.io/astral-sh/uv:0.13.15-python3.13-alpine@sha256:d345e98c59fd42fe68130a5672fb6ecbc05aa81ef9ba64ba26297e4fed9b0360

ENV UV_COMPILE_BYTECODE=1 \
    UV_LINK_MODE=copy \
    UV_PYTHON_DOWNLOADS=never \
    UV_PROJECT_ENVIRONMENT=/opt/venv

WORKDIR /setup
# Dependencies come only from uv.lock (--frozen): a build never resolves new versions.
COPY pyproject.toml uv.lock .python-version ./
RUN uv sync --frozen --no-dev --no-install-project && rm -rf /root/.cache/uv
COPY starfish_setup.py ./

# Runs the baked environment directly: no network, no package install at start.
ENTRYPOINT ["/opt/venv/bin/python", "-I", "/setup/starfish_setup.py"]
