# The mock external world (stdlib Python, no dependencies). Build from the repo root:
#   docker build -f docker/mock-world.Dockerfile -t relay-mock-world .
FROM python:3.13-alpine
RUN adduser -S -u 10001 world
COPY scripts/mock_world.py /mock_world.py
USER world
ENV PORT=9210
EXPOSE 9210
# Hosts like Render pick the port through $PORT.
CMD ["sh", "-c", "exec python -u /mock_world.py --port \"$PORT\""]
