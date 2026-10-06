import argparse
import math
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

WIDTH = 1280
HEIGHT = 360
FRAME_COUNT = 80
FRAME_DURATION = 100
THEMES = {
    "light": {"background": "#F7F8F9", "ink": "#262A2E", "line": "#697178"},
    "dark": {"background": "#171A1D", "ink": "#ECEEF0", "line": "#A4ABB2"},
}
FONT_PATH = None
BOLD_FONT_PATH = None


@dataclass(frozen=True)
class Node:
    name: str
    bounds: tuple
    label: str
    decision: bool = False


@dataclass(frozen=True)
class Edge:
    source: str
    target: str
    points: tuple
    label: str = ""
    label_position: tuple = ()


@dataclass(frozen=True)
class Story:
    title: str
    note: str
    nodes: tuple
    edges: tuple
    paths: tuple


@lru_cache(maxsize=64)
def font(size, bold=False):
    return ImageFont.truetype(str(BOLD_FONT_PATH if bold else FONT_PATH), size)


def text(draw, center, value, colors, size=22, bold=False, max_width=1180):
    lines = value.split("\n")
    for index, line in enumerate(lines):
        if draw.textlength(line, font=font(size, bold)) > max_width:
            raise ValueError(f"Text exceeds its bounds: {line}")
        position = (center[0], center[1] + (index - (len(lines) - 1) / 2) * (size + 10))
        bounds = draw.textbbox(position, line, font=font(size, bold), anchor="mm")
        if bounds[0] < 0 or bounds[1] < 0 or bounds[2] > WIDTH or bounds[3] > HEIGHT:
            raise ValueError(f"Text exceeds the canvas: {line}")
        draw.text(position, line, font=font(size, bold), fill=colors["ink"], anchor="mm")


def line_points(points, fraction):
    lengths = [math.dist(start, finish) for start, finish in zip(points, points[1:])]
    remaining = sum(lengths) * max(0, min(1, fraction))
    traced = [points[0]]
    for start, finish, length in zip(points, points[1:], lengths):
        if remaining >= length:
            traced.append(finish)
            remaining -= length
        else:
            ratio = remaining / length if length else 0
            traced.append((start[0] + (finish[0] - start[0]) * ratio,
                           start[1] + (finish[1] - start[1]) * ratio))
            break
    return traced


def arrow(draw, points, colors, fraction=0, static=False):
    draw.line(points, fill=colors["ink"] if static else colors["line"], width=1)
    if fraction > 0 and not static:
        draw.line(line_points(points, fraction), fill=colors["ink"], width=2)
    start, finish = points[-2:]
    angle = math.atan2(finish[1] - start[1], finish[0] - start[0])
    for offset in (-0.45, 0.45):
        tail = (finish[0] - 9 * math.cos(angle + offset), finish[1] - 9 * math.sin(angle + offset))
        draw.line((tail, finish), fill=colors["ink"] if static or fraction >= 1 else colors["line"], width=1)


def render(story, colors, progress=0, static=False):
    image = Image.new("RGB", (WIDTH, HEIGHT), colors["background"])
    draw = ImageDraw.Draw(image)
    title_width = draw.textlength(story.title, font=font(28, True))
    text(draw, (40 + title_width / 2, 36), story.title, colors, 28, True)
    text(draw, (WIDTH / 2, 339), story.note, colors, 17)
    scenario_position = min(len(story.paths) - 0.001, progress * len(story.paths))
    path = story.paths[int(scenario_position)]
    step_position = min(len(path) - 0.001, (scenario_position % 1) * (len(path) + 0.6))
    step_index = int(step_position)
    fraction = min(1, (step_position % 1) * 1.3)
    visited = set(zip(path[:step_index], path[1:step_index + 1]))
    current_edge = (path[step_index - 1], path[step_index]) if step_index else None
    for edge in story.edges:
        edge_key = (edge.source, edge.target)
        amount = fraction if edge_key == current_edge else (1 if edge_key in visited else 0)
        arrow(draw, edge.points, colors, amount, static)
        if edge.label:
            text(draw, edge.label_position, edge.label, colors, 18, max_width=360)
    for node in story.nodes:
        left, top, right, bottom = node.bounds
        active = not static and node.name == path[step_index]
        stroke = colors["ink"] if active or static else colors["line"]
        center = ((left + right) / 2, (top + bottom) / 2)
        if node.decision:
            shape = [(center[0], top), (right, center[1]), (center[0], bottom), (left, center[1])]
            draw.polygon(shape, fill=colors["background"])
            draw.line(shape + [shape[0]], fill=stroke, width=2 if active else 1)
        else:
            draw.rectangle(node.bounds, fill=colors["background"], outline=stroke, width=2 if active else 1)
        text(draw, center, node.label, colors, 22, active, right - left - (38 if node.decision else 24))
    return image


def stories():
    return {
        "choose-route": Story("选择线路", "示例：/dx。目标入口必须能被客户端访问。", (
            Node("choose", (54, 132, 234, 204), "选择线路\n/dx"),
            Node("permission", (318, 114, 518, 222), "有线路权限？", True),
            Node("send", (604, 132, 814, 204), "发送 Transfer"),
            Node("connect", (940, 132, 1226, 204), "客户端重连目标入口"),
            Node("denied", (324, 264, 512, 314), "提示权限不足"),
        ), (
            Edge("choose", "permission", ((234, 168), (318, 168))),
            Edge("permission", "send", ((518, 168), (604, 168)), "是", (560, 145)),
            Edge("send", "connect", ((814, 168), (940, 168))),
            Edge("permission", "denied", ((418, 222), (418, 264)), "否", (445, 242)),
        ), (("choose", "permission", "send", "connect"),)),
        "rule-matching": Story("规则匹配", "未命中任何规则时，插件读取历史偏好。", (
            Node("context", (44, 132, 254, 204), "读取登录条件"),
            Node("match", (328, 110, 530, 226), "规则匹配？", True),
            Node("next", (328, 252, 530, 324), "还有规则？", True),
            Node("history", (650, 252, 876, 312), "读取历史偏好"),
            Node("action", (614, 118, 876, 218), "执行一个动作\n转移 / 拒绝 / 跳过"),
            Node("stop", (962, 118, 1226, 218), "按动作处理登录\n停止检查后续规则"),
        ), (
            Edge("context", "match", ((254, 168), (328, 168))),
            Edge("match", "next", ((429, 226), (429, 252)), "否", (452, 239)),
            Edge("next", "match", ((530, 288), (568, 288), (568, 88), (429, 88), (429, 110)), "是，下一条", (499, 73)),
            Edge("next", "history", ((429, 324), (900, 324), (900, 282), (876, 282)), "否", (590, 309)),
            Edge("match", "action", ((530, 168), (614, 168)), "是", (580, 143)),
            Edge("action", "stop", ((876, 168), (962, 168))),
        ), (("context", "match", "next", "match", "action", "stop"),)),
        "backend-isolation": Story("隔离后端 IP", "由防火墙与安全转发实现隔离。目标代理地址仍对客户端可见。", (
            Node("client", (54, 100, 248, 160), "公网玩家"),
            Node("proxy", (368, 100, 588, 160), "公开代理入口"),
            Node("backend", (958, 100, 1226, 160), "受保护的后端"),
            Node("direct", (54, 240, 308, 300), "绕过代理直接连接"),
            Node("trusted", (504, 216, 704, 324), "来自\n可信代理？", True),
            Node("reject", (958, 240, 1226, 300), "防火墙拒绝"),
        ), (
            Edge("client", "proxy", ((248, 130), (368, 130))),
            Edge("proxy", "backend", ((588, 130), (958, 130)), "防火墙允许可信代理", (774, 105)),
            Edge("direct", "trusted", ((308, 270), (504, 270))),
            Edge("trusted", "reject", ((704, 270), (958, 270)), "否", (830, 246)),
            Edge("trusted", "backend", ((604, 216), (604, 190), (1092, 190), (1092, 160)), "是", (642, 174)),
        ), (("client", "proxy", "backend"), ("direct", "trusted", "reject"))),
        "latency-monitoring": Story("延迟提醒", "插件只测当前连接。建议不是候选入口的测速结果。", (
            Node("sample", (54, 123, 254, 197), "采集当前连接延迟"),
            Node("high", (352, 102, 568, 218), "持续高延迟？", True),
            Node("wait", (352, 264, 568, 314), "继续采样"),
            Node("suggest", (666, 123, 924, 197), "提示可尝试的入口"),
            Node("choice", (1032, 123, 1226, 197), "玩家决定\n是否切换"),
        ), (
            Edge("sample", "high", ((254, 160), (352, 160))),
            Edge("high", "wait", ((460, 218), (460, 264)), "否", (486, 241)),
            Edge("wait", "sample", ((352, 289), (154, 289), (154, 197))),
            Edge("high", "suggest", ((568, 160), (666, 160)), "是", (617, 138)),
            Edge("suggest", "choice", ((924, 160), (1032, 160))),
        ), (("sample", "high", "wait", "sample", "high", "suggest", "choice"),)),
        "history-memory": Story("历史偏好", "插件按 UUID 保存提交的选择，不确认目标入口到达。", (
            Node("choose", (40, 136, 216, 204), "玩家选择入口"),
            Node("save", (296, 136, 516, 204), "H2 保存偏好"),
            Node("login", (596, 136, 794, 204), "下次普通登录"),
            Node("valid", (858, 110, 1062, 230), "通过\n转移校验？", True),
            Node("send", (1120, 132, 1248, 208), "发送\nTransfer"),
            Node("stay", (858, 264, 1062, 314), "保留当前入口"),
        ), (
            Edge("choose", "save", ((216, 170), (296, 170))),
            Edge("save", "login", ((516, 170), (596, 170))),
            Edge("login", "valid", ((794, 170), (858, 170))),
            Edge("valid", "send", ((1062, 170), (1120, 170)), "是", (1090, 148)),
            Edge("valid", "stay", ((960, 230), (960, 264)), "否", (985, 246)),
        ), (("choose", "save", "login", "valid", "send"),)),
        "transfer-guards": Story("转移保护", "自动转移还检查 Transfer 握手、近期失败和冷却。所有请求都检查重复转移。", (
            Node("request", (34, 129, 188, 191), "转移请求"),
            Node("version", (236, 105, 406, 215), "版本支持？", True),
            Node("permission", (461, 105, 631, 215), "权限允许？", True),
            Node("valid", (686, 105, 884, 215), "本次转移\n校验通过？", True),
            Node("send", (964, 129, 1232, 191), "发送 Transfer"),
            Node("stop", (530, 270, 770, 318), "不发送 Transfer"),
        ), (
            Edge("request", "version", ((188, 160), (236, 160))),
            Edge("version", "permission", ((406, 160), (461, 160)), "是", (433, 135)),
            Edge("permission", "valid", ((631, 160), (686, 160)), "是", (658, 135)),
            Edge("valid", "send", ((884, 160), (964, 160)), "是", (924, 135)),
            Edge("version", "stop", ((321, 215), (321, 294), (530, 294)), "否", (345, 242)),
            Edge("permission", "stop", ((546, 215), (546, 242), (650, 242), (650, 270)), "否", (567, 228)),
            Edge("valid", "stop", ((785, 215), (785, 294), (770, 294)), "否", (809, 242)),
        ), (("request", "version", "stop"), ("request", "version", "permission", "valid", "send"))),
    }


def palette(colors):
    background = tuple(bytes.fromhex(colors["background"][1:]))
    ink = tuple(bytes.fromhex(colors["ink"][1:]))
    values = [tuple(bytes.fromhex(value[1:])) for value in colors.values()]
    for level in range(1, 32):
        values.append(tuple(round(base + (channel - base) * level / 32) for base, channel in zip(background, ink)))
    values += [background] * (256 - len(values))
    result = Image.new("P", (1, 1))
    result.putpalette([channel for color in values for channel in color])
    return result


def find_font(requested, bold=False):
    if requested:
        if Path(requested).is_file():
            return Path(requested)
        raise SystemExit(f"Font does not exist: {requested}")
    candidates = [
        "C:/Windows/Fonts/msyhbd.ttc" if bold else "C:/Windows/Fonts/msyh.ttc",
        "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc" if bold else "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
        "/System/Library/Fonts/PingFang.ttc",
    ]
    for candidate in candidates:
        if Path(candidate).is_file():
            return Path(candidate)
    raise SystemExit("需要中文字体，请传入 --font 和 --font-bold 的字体路径")


def validate(story):
    nodes = {node.name for node in story.nodes}
    if len(nodes) != len(story.nodes):
        raise ValueError(f"Duplicate nodes: {story.title}")
    edges = {(edge.source, edge.target) for edge in story.edges}
    for edge in story.edges:
        if edge.source not in nodes or edge.target not in nodes or len(edge.points) < 2:
            raise ValueError(f"Invalid edge: {edge}")
        if any(not 0 <= left <= WIDTH or not 0 <= top <= HEIGHT for left, top in edge.points):
            raise ValueError(f"Edge exceeds the canvas: {edge}")
    for path in story.paths:
        if any(name not in nodes for name in path) or any(pair not in edges for pair in zip(path, path[1:])):
            raise ValueError(f"Invalid animation path: {path}")


def main():
    global FONT_PATH, BOLD_FONT_PATH
    parser = argparse.ArgumentParser(description="Render minimal animated decision flowcharts for SimpleTransfer")
    parser.add_argument("--font")
    parser.add_argument("--font-bold")
    parser.add_argument("--only", nargs="+", help="Render only the specified core features")
    parser.add_argument("--theme", choices=("both", "light", "dark"), default="both")
    parser.add_argument("--output", type=Path, default=Path(__file__).resolve().parents[1] / "docs" / "assets")
    options = parser.parse_args()
    FONT_PATH = find_font(options.font)
    BOLD_FONT_PATH = find_font(options.font_bold, bold=True)
    font.cache_clear()
    selected = stories()
    if options.only:
        unknown = set(options.only) - selected.keys()
        if unknown:
            parser.error("Unknown feature: " + ", ".join(sorted(unknown)))
        selected = {name: story for name, story in selected.items() if name in options.only}
    options.output.mkdir(parents=True, exist_ok=True)
    for theme, colors in THEMES.items():
        if options.theme not in ("both", theme):
            continue
        shared_palette = palette(colors)
        suffix = "-dark" if theme == "dark" else ""
        for name, story in selected.items():
            validate(story)
            frames = [render(story, colors, index / FRAME_COUNT).quantize(palette=shared_palette, dither=Image.Dither.NONE)
                      for index in range(FRAME_COUNT)]
            destination = options.output / f"{name}{suffix}.gif"
            frames[0].save(destination, save_all=True, append_images=frames[1:], duration=FRAME_DURATION,
                           loop=0, optimize=True, disposal=1)
            render(story, colors, static=True).save(options.output / f"{name}{suffix}.png")
            print(f"{destination.name}: {destination.stat().st_size / 1024:.0f} KiB")


if __name__ == "__main__":
    main()
