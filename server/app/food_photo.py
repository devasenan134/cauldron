"""A photo of the food for a recipe that came from a video, instead of the video's cover (which is
often a face and big letters).

Gemini says when the finished dish is on screen, and that frame is cut out of the video. YouTube may
not hand the video to a server; then one of the three stills it publishes for every video, the one
nearest that moment, stands in.
"""
import logging
import os
import re
import subprocess
from pathlib import Path

import httpx

log = logging.getLogger("cauldron.photo")

FFMPEG = os.environ.get("CAULDRON_FFMPEG", "ffmpeg")
STILLS = {1: 0.25, 2: 0.5, 3: 0.75}  # YouTube's own stills: which, and about how far into the video
STILL_SIZES = ("maxres", "hq720_", "sd", "hq")

WHEN = ("The time in the video, in seconds from its start, where the finished dish is shown best: plated or in the pan, close "
        "up, sharp, filling most of the frame, with no face, no hands in front and no text over it. If the finished dish is "
        "never shown well, the best such shot of the food being cooked. Null only if food is never shown.")
SCHEMA = {"type": "object", "properties": {"food_photo_seconds": {"type": ["number", "null"], "description": WHEN}},
          "required": ["food_photo_seconds"]}
PROMPT = "This is a cooking video. Find the moment to use as the photo of the dish in a recipe app."


def seconds_in(data: dict, duration: float | None) -> float | None:
    """Gemini's answer, if it's a moment in the video."""
    try:
        at = float(data.get("food_photo_seconds"))
    except (TypeError, ValueError):
        return None
    if not 0 <= at < float("inf") or (duration and at > duration):
        return None
    # The very last frame may not decode.
    return min(at, max(0.0, duration - 1)) if duration else at


def frame(source: str, at: float, headers: dict | None = None) -> bytes | None:
    """The sharpest-looking frame of the second and a half around a moment, as a JPEG at most 1280 wide."""
    cmd = [FFMPEG, "-hide_banner", "-loglevel", "error", "-nostdin"]
    if headers:
        cmd += ["-headers", "".join(f"{k}: {v}\r\n" for k, v in headers.items())]
    cmd += ["-ss", f"{max(0.0, at - 0.5):.2f}", "-t", "1.5", "-i", source, "-an",
            "-vf", "thumbnail=60,scale='min(1280,iw)':-2", "-frames:v", "1", "-q:v", "3", "-f", "mjpeg", "pipe:1"]
    try:
        out = subprocess.run(cmd, capture_output=True, timeout=90, check=False)
    except (OSError, subprocess.TimeoutExpired) as e:
        log.warning("no frame: %s", type(e).__name__)
        return None
    if out.returncode or not out.stdout.startswith(b"\xff\xd8"):
        log.warning("no frame: %s", out.stderr.decode(errors="replace")[-200:])
        return None
    return out.stdout


def stream(info: dict) -> dict | None:
    """The video-only stream to cut the frame from: 720p or more when there is one, and no bigger than needed."""
    streams = [f for f in info.get("formats") or [] if f.get("vcodec") not in (None, "none") and f.get("protocol") == "https"
               and (httpx.URL(f["url"]).host or "").endswith(".googlevideo.com")]
    # The short side, so a vertical video isn't taken for a big one. H.264 decodes everywhere.
    side = {id(f): min(f.get("height") or 0, f.get("width") or 0) for f in streams}
    return min(streams, key=lambda f: (side[id(f)] < 720, abs(side[id(f)] - 720), not str(f["vcodec"]).startswith("avc")), default=None)


def still(video_id: str, at: float, duration: float | None) -> bytes | None:
    n = min(STILLS, key=lambda k: abs(STILLS[k] - at / duration)) if duration else 3
    with httpx.Client(timeout=20) as http:
        for size in STILL_SIZES:
            try:
                r = http.get(f"https://i.ytimg.com/vi/{video_id}/{size}{n}.jpg")
            except httpx.HTTPError:
                return None
            if r.status_code == 200 and r.content.startswith(b"\xff\xd8"):
                return r.content
    return None


def food_photo(kind: str, info: dict, at: float | None, media: Path | None) -> bytes | None:
    """The dish at that moment, as a JPEG; None if there's no getting it (the cover stays then)."""
    if at is None:
        return None
    if media is not None:
        return frame(str(media), at)
    if kind != "youtube" or not re.fullmatch(r"[\w-]{11}", info.get("id") or ""):
        return None
    if best := stream(info):
        if photo := frame(best["url"], at, best.get("http_headers")):
            return photo
    return still(info["id"], at, info.get("duration"))


def save(photo: bytes, folder: Path) -> str:
    folder.mkdir(parents=True, exist_ok=True)
    name = f"food-{os.urandom(12).hex()}.jpg"
    (folder / name).write_bytes(photo)
    return f"/api/images/{name}"


def is_cover(recipe) -> bool:
    """Still the picture the import took from the video: not a photo of the food, nor one you added yourself."""
    url = recipe.image_url or ""
    return bool(recipe.video_url) and (not url or "ytimg.com/" in url or re.fullmatch(r"/api/images/[0-9a-f]{24}\.\w+", url) is not None)
