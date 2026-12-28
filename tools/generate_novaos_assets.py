#!/usr/bin/env python3
"""Generate NovaOS wallpapers, boot animation, splash art, and Vorbis tones."""

from __future__ import annotations

import argparse
import math
import shutil
import struct
import subprocess
import tempfile
import wave
import zipfile
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont


WIDTH = 1080
HEIGHT = 2400
CYAN = (0, 229, 255)
VIOLET = (110, 86, 255)
WHITE = (244, 247, 250)
OBSIDIAN = (5, 7, 11)
FPS = 60

ROOT = Path(__file__).resolve().parents[1]
MEDIA = ROOT / "media"
WALLPAPERS = MEDIA / "wallpapers"
OVERLAY_RES = (
    ROOT
    / "overlay/common/frameworks/base/core/res/res/drawable-nodpi"
)
AUDIO_DIRS = {
    "Nova_Wake.ogg": MEDIA / "audio/ui",
    "Nova_Done.ogg": MEDIA / "audio/ui",
    "Nova_Notify.ogg": MEDIA / "audio/notifications",
    "Nova_Ring.ogg": MEDIA / "audio/ringtones",
    "Nova_Alarm.ogg": MEDIA / "audio/alarms",
}


def _font(size: int) -> ImageFont.ImageFont:
    return ImageFont.load_default(size=size)


def make_wallpaper() -> Image.Image:
    image = Image.new("RGB", (WIDTH, HEIGHT), OBSIDIAN)
    glow = Image.new("RGBA", (WIDTH, HEIGHT), (0, 0, 0, 0))
    draw = ImageDraw.Draw(glow)
    for index in range(13):
        points = []
        for x in range(-80, WIDTH + 81, 12):
            phase = (x / WIDTH) * math.tau + index * 0.075
            y = int(HEIGHT * 0.54 + math.sin(phase) * 112 + index * 6)
            points.append((x, y))
        color = CYAN if index < 7 else VIOLET
        alpha = max(3, 17 - index)
        draw.line(points, fill=(*color, alpha), width=7 if index < 2 else 4)
    glow = glow.filter(ImageFilter.GaussianBlur(34))
    image = Image.alpha_composite(image.convert("RGBA"), glow)

    highlight = Image.new("RGBA", (WIDTH, HEIGHT), (0, 0, 0, 0))
    draw = ImageDraw.Draw(highlight)
    points = []
    for x in range(-80, WIDTH + 81, 8):
        phase = (x / WIDTH) * math.tau
        y = int(HEIGHT * 0.54 + math.sin(phase) * 112)
        points.append((x, y))
    draw.line(points, fill=(*CYAN, 40), width=2)
    return Image.alpha_composite(image, highlight).convert("RGB")


def _centered(draw: ImageDraw.ImageDraw, text: str, y: int, size: int, fill) -> None:
    font = _font(size)
    bounds = draw.textbbox((0, 0), text, font=font)
    x = (WIDTH - (bounds[2] - bounds[0])) // 2
    draw.text((x, y), text, font=font, fill=fill)


def make_splash() -> Image.Image:
    image = Image.new("RGB", (WIDTH, HEIGHT), (0, 0, 0))
    glow = Image.new("RGBA", (WIDTH, HEIGHT), (0, 0, 0, 0))
    draw = ImageDraw.Draw(glow)
    center = (WIDTH // 2, HEIGHT // 2)
    draw.ellipse((center[0] - 144, center[1] - 144, center[0] + 144, center[1] + 144),
                 outline=(*CYAN, 140), width=7)
    glow = glow.filter(ImageFilter.GaussianBlur(28))
    image = Image.alpha_composite(image.convert("RGBA"), glow)
    draw = ImageDraw.Draw(image)
    draw.ellipse((center[0] - 120, center[1] - 120, center[0] + 120, center[1] + 120),
                 outline=(*CYAN, 255), width=5)
    draw.ellipse((center[0] - 88, center[1] - 88, center[0] + 88, center[1] + 88),
                 outline=(*WHITE, 245), width=3)
    draw.line((center[0] - 48, center[1] + 33, center[0] - 48, center[1] - 33,
               center[0] + 48, center[1] + 33, center[0] + 48, center[1] - 33),
              fill=(*WHITE, 255), width=4, joint="curve")
    _centered(draw, "N O V A   O S", center[1] + 168, 18, WHITE)
    _centered(draw, "InfYNova Labs", center[1] + 208, 16, CYAN)
    return image.convert("RGB")


def _animation_frame(index: int, formation_frames: int) -> Image.Image:
    image = Image.new("RGB", (WIDTH, HEIGHT), OBSIDIAN)
    glow = Image.new("RGBA", (WIDTH, HEIGHT), (0, 0, 0, 0))
    draw = ImageDraw.Draw(glow)
    cx, cy = WIDTH // 2, HEIGHT // 2
    if index < formation_frames:
        progress = index / max(1, formation_frames - 1)
        radius = int(255 - progress * 112)
        draw.ellipse((cx - radius, cy - radius, cx + radius, cy + radius),
                     outline=(*CYAN, 110), width=8)
        for orb in range(4):
            angle = (math.tau * orb / 4) + progress * math.tau * 0.8
            orbit = int(340 - progress * 196)
            px = int(cx + math.cos(angle) * orbit)
            py = int(cy + math.sin(angle) * orbit)
            dot_r = 8 + int(progress * 7)
            color = CYAN if orb % 2 == 0 else VIOLET
            draw.ellipse((px - dot_r, py - dot_r, px + dot_r, py + dot_r),
                         fill=(*color, 210))
    else:
        phase = (index - formation_frames) / FPS
        breath = 0.5 + 0.5 * math.sin(math.tau * phase / 2.4)
        radius = int(132 + breath * 14)
        alpha = int(70 + breath * 110)
        draw.ellipse((cx - radius, cy - radius, cx + radius, cy + radius),
                     outline=(*CYAN, alpha), width=8)
        for orb in range(3):
            orbit = 82 + int(breath * 10)
            angle = math.tau * orb / 3 + phase * 0.42
            px = int(cx + math.cos(angle) * orbit)
            py = int(cy + math.sin(angle) * orbit)
            draw.ellipse((px - 6, py - 6, px + 6, py + 6), fill=(*VIOLET, alpha))

    glow = glow.filter(ImageFilter.GaussianBlur(24))
    image = Image.alpha_composite(image.convert("RGBA"), glow)
    draw = ImageDraw.Draw(image)
    if index >= formation_frames:
        phase = (index - formation_frames) / FPS
        breath = 0.5 + 0.5 * math.sin(math.tau * phase / 2.4)
        radius = int(128 + breath * 14)
        draw.ellipse((WIDTH // 2 - radius, HEIGHT // 2 - radius,
                      WIDTH // 2 + radius, HEIGHT // 2 + radius),
                     outline=(*CYAN, 210), width=4)
        _centered(draw, "N O V A   O S — InfYNova Labs", HEIGHT // 2 + 190, 18, WHITE)
    else:
        progress = index / max(1, formation_frames - 1)
        radius = int(255 - progress * 112)
        draw.ellipse((WIDTH // 2 - radius, HEIGHT // 2 - radius,
                      WIDTH // 2 + radius, HEIGHT // 2 + radius),
                     outline=(*CYAN, 230), width=5)
    return image.convert("RGB")


def _zip_write(zip_file: zipfile.ZipFile, name: str, payload: bytes) -> None:
    info = zipfile.ZipInfo(name, date_time=(2020, 1, 1, 0, 0, 0))
    info.compress_type = zipfile.ZIP_STORED
    info.external_attr = 0o644 << 16
    zip_file.writestr(info, payload)


def make_bootanimation() -> None:
    boot_path = MEDIA / "bootanimation.zip"
    formation_frames = FPS
    breathing_frames = FPS * 3
    with zipfile.ZipFile(boot_path, "w", compression=zipfile.ZIP_STORED) as archive:
        _zip_write(archive, "desc.txt", f"{WIDTH} {HEIGHT} {FPS}\np 1 0 part0\np 0 0 part1\n".encode())
        for part, count, start in (
            ("part0", formation_frames, 0),
            ("part1", breathing_frames, formation_frames),
        ):
            for frame in range(count):
                image = _animation_frame(start + frame, formation_frames)
                from io import BytesIO

                buffer = BytesIO()
                image.save(buffer, format="PNG", optimize=False, compress_level=6)
                _zip_write(archive, f"{part}/{frame:05d}.png", buffer.getvalue())


def _tone_samples(name: str, duration: float, sample_rate: int = 44100) -> list[int]:
    notes: list[tuple[float, float, float, float]] = []
    if name == "Nova_Wake.ogg":
        notes = [(0.0, duration, 1850.0, 0.28)]
    elif name == "Nova_Done.ogg":
        notes = [(0.0, duration, 523.25, 0.18), (0.015, duration - 0.015, 783.99, 0.12)]
    elif name == "Nova_Notify.ogg":
        notes = [(0.0, 0.28, 987.77, 0.2), (0.19, 0.36, 1318.51, 0.16)]
    elif name == "Nova_Ring.ogg":
        notes = [
            (0.0, 0.44, 659.25, 0.17), (0.0, 0.42, 783.99, 0.12),
            (0.48, 0.44, 987.77, 0.17), (0.48, 0.42, 1174.66, 0.12),
            (0.96, 0.44, 783.99, 0.17), (0.96, 0.42, 987.77, 0.12),
            (1.44, 0.52, 659.25, 0.17), (1.44, 0.5, 880.0, 0.12),
            (2.0, 0.58, 523.25, 0.15), (2.0, 0.56, 783.99, 0.11),
        ]
    else:
        for index in range(8):
            start = index * 0.85
            note_duration = min(1.0, duration - start)
            frequency = 440.0 + index * 46.0
            notes.append((start, note_duration, frequency, 0.12))

    count = int(duration * sample_rate)
    output = []
    for sample_index in range(count):
        time = sample_index / sample_rate
        value = 0.0
        for start, note_duration, frequency, volume in notes:
            elapsed = time - start
            if 0.0 <= elapsed < note_duration:
                attack = min(1.0, elapsed / 0.008)
                release = min(1.0, (note_duration - elapsed) / 0.045)
                envelope = min(attack, release) * math.exp(-elapsed * 2.1)
                tone = math.sin(math.tau * frequency * elapsed)
                tone += 0.22 * math.sin(math.tau * frequency * 2.01 * elapsed)
                tone += 0.08 * math.sin(math.tau * frequency * 3.98 * elapsed)
                value += tone * envelope * volume
        output.append(max(-32767, min(32767, int(value * 32767))))
    return output


def _write_wav(path: Path, samples: list[int], sample_rate: int = 44100) -> None:
    with wave.open(str(path), "wb") as stream:
        stream.setnchannels(1)
        stream.setsampwidth(2)
        stream.setframerate(sample_rate)
        stream.writeframes(struct.pack(f"<{len(samples)}h", *samples))


def _normalize_ogg_serial(path: Path, serial: int) -> None:
    data = bytearray(path.read_bytes())
    offset = 0
    crc_table = _ogg_crc_table()
    while offset < len(data):
        if offset + 27 > len(data) or data[offset : offset + 4] != b"OggS":
            raise ValueError(f"Invalid Ogg page in {path} at byte {offset}")
        segment_count = data[offset + 26]
        header_end = offset + 27 + segment_count
        if header_end > len(data):
            raise ValueError(f"Truncated Ogg segment table in {path}")
        page_end = header_end + sum(data[offset + 27 : header_end])
        if page_end > len(data):
            raise ValueError(f"Truncated Ogg page in {path}")

        data[offset + 14 : offset + 18] = struct.pack("<I", serial)
        data[offset + 22 : offset + 26] = b"\0\0\0\0"
        checksum = 0
        for value in data[offset:page_end]:
            table_index = ((checksum >> 24) ^ value) & 0xFF
            checksum = ((checksum << 8) & 0xFFFFFFFF) ^ crc_table[table_index]
        data[offset + 22 : offset + 26] = struct.pack("<I", checksum)
        offset = page_end
    path.write_bytes(data)


def _ogg_crc_table() -> tuple[int, ...]:
    table = []
    for value in range(256):
        checksum = value << 24
        for _ in range(8):
            checksum = ((checksum << 1) ^ 0x04C11DB7) & 0xFFFFFFFF if checksum & 0x80000000 else (checksum << 1) & 0xFFFFFFFF
        table.append(checksum)
    return tuple(table)


def make_audio(encoder: str | None) -> None:
    if encoder is None:
        raise RuntimeError("ffmpeg is required to encode the NovaOS Vorbis suite.")
    durations = {
        "Nova_Wake.ogg": 0.04,
        "Nova_Done.ogg": 0.16,
        "Nova_Notify.ogg": 0.58,
        "Nova_Ring.ogg": 2.8,
        "Nova_Alarm.ogg": 8.0,
    }
    with tempfile.TemporaryDirectory(prefix="novaos-audio-") as temporary:
        temporary_path = Path(temporary)
        for filename, duration in durations.items():
            destination_dir = AUDIO_DIRS[filename]
            destination_dir.mkdir(parents=True, exist_ok=True)
            wav_path = temporary_path / f"{filename}.wav"
            ogg_path = destination_dir / filename
            _write_wav(wav_path, _tone_samples(filename, duration))
            subprocess.run(
                [
                    encoder, "-nostdin", "-v", "error", "-y",
                    "-i", str(wav_path), "-map_metadata", "-1",
                    "-c:a", "libvorbis", "-q:a", "4",
                    str(ogg_path),
                ],
                check=True,
            )
            _normalize_ogg_serial(ogg_path, 0x4E4F5641)


def generate(include_audio: bool, encoder: str | None) -> None:
    WALLPAPERS.mkdir(parents=True, exist_ok=True)
    OVERLAY_RES.mkdir(parents=True, exist_ok=True)
    wallpaper = make_wallpaper()
    wallpaper.save(WALLPAPERS / "default_wallpaper.png", format="PNG", optimize=False)
    wallpaper.save(WALLPAPERS / "keyguard_default_wallpaper.png", format="PNG", optimize=False)
    wallpaper.save(OVERLAY_RES / "default_wallpaper.png", format="PNG", optimize=False)
    make_splash().save(MEDIA / "novaos_splash.png", format="PNG", optimize=False)
    make_bootanimation()
    if include_audio:
        make_audio(encoder)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--skip-audio",
        action="store_true",
        help="Generate graphics and boot animation without invoking ffmpeg.",
    )
    parser.add_argument(
        "--ffmpeg",
        help="Path to ffmpeg when it is not available on PATH.",
    )
    args = parser.parse_args()
    encoder = args.ffmpeg or shutil.which("ffmpeg")
    generate(include_audio=not args.skip_audio, encoder=encoder)


if __name__ == "__main__":
    main()
