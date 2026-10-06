import argparse
import math
from functools import lru_cache
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

WIDTH = 1280
HEIGHT = 360
FRAME_COUNT = 80
FRAME_DURATION = 100
COLORS = {
    "background": "#0D1726",
    "panel": "#142338",
    "line": "#2A4058",
    "text": "#E8F0F7",
    "muted": "#91A9C1",
    "cyan": "#53D6E7",
    "green": "#75E3B1",
    "amber": "#FFD07C",
    "red": "#FF8198",
    "blue": "#819DFF",
}
FONT_PATH = None
BOLD_FONT_PATH = None


@lru_cache(maxsize=64)
def font(size, bold=False):
    return ImageFont.truetype(str(BOLD_FONT_PATH if bold else FONT_PATH), size)


def text(draw, position, value, size=21, color="text", bold=False, width=None):
    if width:
        while size > 13 and draw.textlength(value, font=font(size, bold)) > width:
            size -= 1
    draw.text(position, value, font=font(size, bold), fill=COLORS.get(color, color))


def panel(draw, bounds, title, lines, accent="cyan"):
    draw.rounded_rectangle(bounds, radius=14, fill=COLORS["panel"], outline=COLORS["line"], width=2)
    left, top, right, bottom = bounds
    draw.rounded_rectangle((left + 18, top + 20, left + 22, top + 46), radius=2, fill=COLORS[accent])
    text(draw, (left + 36, top + 16), title, 23, accent, True, right - left - 56)
    for index, line in enumerate(lines):
        text(draw, (left + 20, top + 61 + index * 32), line, 20, "text" if index == 0 else "muted", width=right - left - 40)


def arrow(draw, start, finish, progress, color="cyan", active=True, reverse=False):
    start_left, start_top = start
    finish_left, finish_top = finish
    draw.line((start, finish), fill=COLORS[color] if active else COLORS["line"], width=3)
    angle = math.atan2(finish_top - start_top, finish_left - start_left)
    triangle = [(finish_left, finish_top)]
    for delta in (0.5, -0.5):
        triangle.append((finish_left - 12 * math.cos(angle + delta), finish_top - 12 * math.sin(angle + delta)))
    draw.polygon(triangle, fill=COLORS[color] if active else COLORS["line"])
    if active:
        for offset in (0, 0.33, 0.66):
            fraction = (progress * 3 + offset) % 1
            if reverse:
                fraction = 1 - fraction
            center_left = start_left + (finish_left - start_left) * fraction
            center_top = start_top + (finish_top - start_top) * fraction
            draw.ellipse((center_left - 4, center_top - 4, center_left + 4, center_top + 4), fill=COLORS[color])


def badge(draw, bounds, label, color="green"):
    draw.rounded_rectangle(bounds, radius=7, outline=COLORS[color], width=2, fill=COLORS["background"])
    left, top, right, bottom = bounds
    label_width = draw.textlength(label, font=font(18, True))
    text(draw, ((left + right - label_width) / 2, top + 8), label, 18, color, True)


def cross(draw, center, color="red", size=10):
    center_left, center_top = center
    draw.line((center_left - size, center_top - size, center_left + size, center_top + size), fill=COLORS[color], width=4)
    draw.line((center_left - size, center_top + size, center_left + size, center_top - size), fill=COLORS[color], width=4)


def base(title, subtitle, footnote, progress, number):
    image = Image.new("RGB", (WIDTH, HEIGHT), COLORS["background"])
    draw = ImageDraw.Draw(image)
    for column in range(0, WIDTH, 40):
        draw.line((column, 0, column, HEIGHT), fill="#101D2E")
    text(draw, (34, 21), "SIMPLETRANSFER", 14, "cyan", True)
    text(draw, (34, 46), title, 29, "text", True)
    text(draw, (450, 52), subtitle, 18, "muted", width=720)
    text(draw, (1205, 27), f"0{number}", 23, "muted", True)
    draw.line((34, 95, 1246, 95), fill=COLORS["line"], width=1)
    text(draw, (34, 310), footnote, 17, "muted", width=1190)
    draw.rectangle((0, HEIGHT - 4, WIDTH * progress, HEIGHT), fill=COLORS["cyan"])
    return image, draw


def choose_route(progress):
    stage = min(3, int(progress * 4))
    image, draw = base("自由选择线路", "查看可用入口 → 选择线路 → 客户端重连", "目标入口必须能被玩家访问；Transfer 会把目标域名和端口发给客户端。", progress, 1)
    panel(draw, (34, 119, 301, 281), "玩家 / 当前 BGP", ["/st list" if stage == 0 else "/dx", "只展示有权限的线路", "Minecraft Java 1.20.5+"])
    panel(draw, (384, 112, 790, 287), "SimpleTransfer", [])
    for index, label in enumerate(["BGP · 普通入口", "DX · 电信入口", "HY · 海外入口"]):
        top = 163 + index * 35
        selected = index == 1 and stage >= 1
        if selected:
            draw.rounded_rectangle((405, top - 3, 769, top + 30), radius=6, fill="#203E48")
        text(draw, (422, top), label, 19, "green" if selected else "muted", selected)
        if selected:
            text(draw, (700, top), "选择", 18, "green")
    panel(draw, (883, 119, 1246, 281), "目标电信入口", ["dx.example.com:25565", "客户端发起新的连接" if stage == 3 else "等待 Transfer 请求", "不是切换后端服务器"], "green" if stage == 3 else "muted")
    arrow(draw, (304, 197), (376, 197), progress, active=stage < 2)
    arrow(draw, (797, 197), (875, 197), progress, "green", active=stage >= 2)
    return image


def rule_matching(progress):
    stage = min(3, int(progress * 4))
    image, draw = base("按规则智能匹配", "多个条件 AND · 从上到下 · 首个命中即停止", "国家、运营商、域名、UUID 与历史条件可组合；示例不代表实时 IP 查询。", progress, 2)
    panel(draw, (34, 119, 308, 282), "玩家上下文", ["地区：中国 · ISP：电信", "has_history = false", "域名：play.example.com"])
    panel(draw, (390, 112, 845, 289), "顺序匹配规则", [])
    rows = [("01  VIP UUID 规则", "不匹配", "muted"), ("02  电信 + 无历史", "命中 DX", "green"), ("03  默认兜底", "停止检查", "muted")]
    for index, (label, result, color) in enumerate(rows):
        top = 164 + index * 35
        visible = stage > index or (index == 1 and stage >= 2)
        text(draw, (412, top), label, 19, color if visible else "muted")
        if visible:
            text(draw, (713, top), result, 18, color, width=115)
    panel(draw, (931, 133, 1246, 272), "路由决策", ["transfer = dx" if stage >= 2 else "等待匹配", "按统一权限 / 版本校验"], "green" if stage >= 2 else "muted")
    arrow(draw, (313, 197), (382, 197), progress, active=stage < 2)
    arrow(draw, (851, 197), (923, 197), progress, "green", active=stage >= 2)
    return image


def backend_isolation(progress):
    stage = min(3, int(progress * 4))
    image, draw = base("隔离后端 IP", "公开代理入口 · 后端仅允许可信代理访问", "隐藏的是后端地址，不是 Transfer 目标入口；隔离依赖防火墙与安全转发，不保证防 DDoS。", progress, 3)
    panel(draw, (34, 117, 286, 255), "公网玩家", ["只连接代理入口", "代理入口 IP 可见"])
    panel(draw, (376, 117, 689, 255), "Velocity 代理", ["公网入口 / 转发连接", "SimpleTransfer 选入口"])
    draw.rounded_rectangle((784, 107, 1246, 272), radius=14, outline=COLORS["green"], width=2, fill=COLORS["panel"])
    text(draw, (804, 122), "受保护的后端网络", 23, "green", True)
    text(draw, (913, 171), "Minecraft 后端", 23)
    text(draw, (913, 205), "私网地址 10.x.x.x", 20, "muted")
    draw.polygon([(824, 165), (877, 165), (873, 207), (850, 229), (827, 207)], outline=COLORS["green"], width=3)
    text(draw, (829, 181), "仅代理", 14, "green", True)
    arrow(draw, (291, 177), (367, 177), progress, active=True)
    arrow(draw, (695, 177), (777, 177), progress, "green", active=stage >= 1)
    for segment in range(310, 803, 17):
        draw.line((segment, 278, segment + 8, 278), fill=COLORS["red"], width=2)
    cross(draw, (760, 278), size=8)
    text(draw, (341, 258), "绕过代理直接访问：防火墙拒绝", 17, "red")
    return image


def latency_monitoring(progress):
    image, draw = base("延迟监控与线路建议", "采样滑动窗口 → 持续高延迟警告 → 运营商建议", "测量当前玩家到代理的延迟；推荐是启发式建议，不是候选线路实测，不会自动择最快线路。", progress, 4)
    panel(draw, (34, 130, 251, 272), "当前连接", ["玩家到代理", "示例阈值 150ms"])
    draw.rounded_rectangle((337, 112, 889, 288), radius=14, fill=COLORS["panel"], outline=COLORS["line"], width=2)
    values = [100, 90, 110, 95, 120, 85, 90, 100, 200, 230, 245, 210, 225, 205, 220, 210, 230, 240, 225, 215]
    count = min(20, 5 + int(progress * 21))
    text(draw, (358, 126), f"最近 {count:02d} / 20 个样本", 21, "cyan", True)
    threshold_top = 272 - 150 * 0.35
    draw.line((361, threshold_top, 858, threshold_top), fill=COLORS["amber"], width=1)
    text(draw, (798, threshold_top - 24), "150ms", 14, "amber")
    points = [(363 + index * 25, 272 - value * 0.35) for index, value in enumerate(values[:count])]
    draw.line(points, fill=COLORS["cyan"], width=3)
    for index, point in enumerate(points):
        color = "amber" if values[index] > 150 else "green"
        draw.ellipse((point[0] - 3, point[1] - 3, point[0] + 3, point[1] + 3), fill=COLORS[color])
    alert = count == 20
    panel(draw, (971, 129, 1246, 273), "持续高延迟" if alert else "积累有效样本", ["电信用户：可尝试 /dx" if alert else "至少 15 个样本再判断", "仅建议，不强制切换"], "amber" if alert else "muted")
    arrow(draw, (258, 202), (329, 202), progress, active=True)
    arrow(draw, (897, 202), (962, 202), progress, "amber", active=alert)
    return image


def history_memory(progress):
    stage = min(3, int(progress * 4))
    image, draw = base("记住上次选择", "记录偏好 → 本机 H2 持久化 → 下次登录读取", "历史是线路偏好，不是到达确认；不同代理的本地数据库不会自动同步。", progress, 5)
    panel(draw, (34, 120, 319, 282), "玩家 Alex", ["第一次选择 /dx" if stage < 2 else "下次 LOGIN 入口登录", "UUID 标识同一玩家", "偏好线路：DX" if stage >= 1 else "等待提交选择"])
    panel(draw, (407, 119, 794, 282), "H2 · playerdata.mv.db", ["UUID → route_name", "Alex 的 UUID → dx" if stage >= 1 else "等待写入偏好", "本机保存，可跨重启读取"], "blue")
    panel(draw, (891, 120, 1246, 282), "历史路由候选", ["读取偏好：dx" if stage >= 2 else "等待下次登录", "重新校验权限 / 版本", "符合条件再发送 Transfer"], "green" if stage == 3 else "muted")
    arrow(draw, (325, 197), (399, 197), progress, "blue", active=stage < 2)
    arrow(draw, (801, 197), (883, 197), progress, "green", active=stage >= 2)
    return image


def transfer_guards(progress):
    stage = min(3, int(progress * 4))
    cases = [
        ("Java 1.20.5+", "版本 / 权限校验通过", "发送 Transfer 请求", "green"),
        ("Java 1.20.4", "协议版本不支持", "留在默认入口", "amber"),
        ("TRANSFER 握手入站", "阻止再次自动路由", "避免入口之间循环", "amber"),
        ("已经连接到目标入口", "域名 + 端口相同", "跳过冗余切换", "green"),
    ]
    source, decision, result, color = cases[stage]
    image, draw = base("兼容与防循环保护", "版本保护 · 权限校验 · Transfer 握手 · 同目标跳过", "重复请求会锁定；源代理请求超时会释放锁，不能确认另一台代理的连接结果。", progress, 6)
    panel(draw, (34, 126, 333, 274), "当前场景", [source, f"场景 {stage + 1} / 4"], color)
    panel(draw, (421, 126, 818, 274), "统一转移校验", [decision, "命令、规则、历史共用入口"], color)
    panel(draw, (908, 126, 1246, 274), "处理结果", [result, "不伪造成功或强制断开"], color)
    arrow(draw, (339, 196), (413, 196), progress, color, active=True)
    arrow(draw, (825, 196), (900, 196), progress, color, active=stage in (0, 3))
    if stage in (1, 2):
        cross(draw, (861, 196), color="amber", size=9)
    return image


def safe_reload(progress):
    stage = min(3, int(progress * 4))
    valid = stage < 2
    published = stage >= 1
    image, draw = base("安全热重载", "先解析校验 → 完整快照切换 → 出错保留旧配置", "支持 /st reload config 或 rules；配置校验失败不会清空当前线路和规则。", progress, 7)
    panel(draw, (34, 121, 328, 279), "待加载的文件", ["config.conf + rules.conf", "线路与规则合法" if valid else "错误：目标 ghost 不存在", "/st reload all"], "cyan" if valid else "red")
    panel(draw, (417, 121, 819, 279), "解析与校验", ["检查端口 / 规则 / 备用线路", "PASS → 发布新快照" if valid else "FAIL → 拒绝替换", "不中途清空在线配置"], "green" if valid else "red")
    panel(draw, (909, 121, 1246, 279), "正在使用的配置", ["有效快照 v2" if published else "有效快照 v1", "DX · BGP · VIP", "失败后仍保留 v2" if stage == 3 else "线路与规则可继续使用"], "green")
    arrow(draw, (334, 195), (409, 195), progress, "cyan" if valid else "red", active=True)
    arrow(draw, (826, 195), (901, 195), progress, "green", active=stage == 1)
    if stage >= 2:
        cross(draw, (862, 195), size=9)
    return image


def route_diagnostics(progress):
    stage = min(3, int(progress * 4))
    image, draw = base("先诊断，再改线路", "管理员 /st check · 只读预览 · 不发送 Transfer", "查看首个匹配规则、历史候选和校验结果；不会切换玩家，也不写入线路偏好。", progress, 8)
    panel(draw, (34, 125, 332, 280), "管理员控制台", ["/st check Alex", "Alex 当前仍在 BGP", "simpletransfer.admin"], "blue")
    panel(draw, (419, 116, 817, 287), "读取当前上下文", ["协议 / 握手 / 当前线路", "规则匹配" if stage >= 1 else "读取玩家上下文", "权限与防循环预检"], "cyan")
    panel(draw, (910, 116, 1246, 287), "诊断输出", ["匹配：电信首选" if stage >= 1 else "等待分析", "候选：dx" if stage >= 2 else "等待线路决策", "预检：SUBMITTED" if stage == 3 else "未执行实际转移"], "green" if stage == 3 else "muted")
    arrow(draw, (338, 197), (411, 197), progress, "blue", active=stage < 2)
    arrow(draw, (824, 197), (902, 197), progress, "cyan", active=stage >= 1)
    return image


def startup_banner(progress):
    stage = min(3, int(progress * 4))
    image, draw = base("像素风启动名称", "Velocity 加载插件时 · 像素字形 · 清晰的就绪信息", "横幅仅在启动时输出；settings.startup_banner_enabled = false 可关闭。", progress, 9)
    draw.rounded_rectangle((34, 112, 814, 287), radius=14, fill=COLORS["panel"], outline=COLORS["line"], width=2)
    text(draw, (56, 125), "Velocity · SimpleTransfer 启动日志", 20, "muted")
    glyphs = {
        "S": ["111", "100", "111", "001", "111"],
        "I": ["111", "010", "010", "010", "111"],
        "M": ["10001", "11011", "10101", "10001", "10001"],
        "P": ["110", "101", "110", "100", "100"],
        "L": ["100", "100", "100", "100", "111"],
        "E": ["111", "100", "110", "100", "111"],
        "T": ["111", "010", "010", "010", "010"],
        "R": ["110", "101", "110", "101", "101"],
        "A": ["010", "101", "111", "101", "101"],
        "N": ["10001", "11001", "10101", "10011", "10001"],
        "F": ["111", "100", "110", "100", "100"],
    }
    for word_index, word in enumerate(["SIMPLE", "TRANSFER"]):
        if stage <= word_index:
            continue
        pixel_left = 208 if word_index == 0 else 176
        for character in word:
            shape = glyphs[character]
            for row_index, row in enumerate(shape):
                for column_index, value in enumerate(row):
                    if value == "1":
                        left = pixel_left + column_index * 8
                        top = 160 + word_index * 58 + row_index * 8
                        draw.rectangle((left, top, left + 6, top + 6), fill=COLORS["cyan"])
            pixel_left += (len(shape[0]) + 1) * 8
    text(draw, (510, 194), "v1.7", 30, "green", True)
    text(draw, (510, 231), "Smart transfer routing", 16, "muted")
    panel(draw, (906, 120, 1246, 282), "加载进度", ["配置校验完成" if stage >= 1 else "正在加载配置", "数据库与命令已就绪" if stage >= 2 else "正在初始化模块", "就绪 · 6 条线路" if stage == 3 else "等待启动完成"], "green" if stage == 3 else "cyan")
    arrow(draw, (821, 197), (897, 197), progress, "green", active=stage == 3)
    return image


def palette():
    colors = [tuple(bytes.fromhex(value[1:])) for value in COLORS.values()]
    background = colors[0]
    expanded = list(colors)
    for color in colors[1:]:
        for level in range(1, 24):
            fraction = level / 24
            mixed = tuple(round(base_value + (channel - base_value) * fraction) for base_value, channel in zip(background, color))
            if mixed not in expanded:
                expanded.append(mixed)
    expanded = (expanded + [background] * 256)[:256]
    result = Image.new("P", (1, 1))
    result.putpalette([channel for color in expanded for channel in color])
    return result


def find_font(requested, bold=False):
    candidates = [requested] if requested else []
    candidates += [
        "C:/Windows/Fonts/msyhbd.ttc" if bold else "C:/Windows/Fonts/msyh.ttc",
        "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc" if bold else "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
        "/System/Library/Fonts/PingFang.ttc",
    ]
    for candidate in candidates:
        if candidate and Path(candidate).is_file():
            return Path(candidate)
    raise SystemExit("需要中文字体，请传入 --font 和 --font-bold 的字体路径")


def main():
    global FONT_PATH, BOLD_FONT_PATH
    parser = argparse.ArgumentParser(description="Generate horizontal SimpleTransfer README feature GIFs")
    parser.add_argument("--font")
    parser.add_argument("--font-bold")
    parser.add_argument("--only", nargs="+", help="Render only the specified animation names")
    parser.add_argument("--output", type=Path, default=Path(__file__).resolve().parents[1] / "docs" / "assets")
    options = parser.parse_args()
    FONT_PATH = find_font(options.font)
    BOLD_FONT_PATH = find_font(options.font_bold, bold=True)
    options.output.mkdir(parents=True, exist_ok=True)
    shared_palette = palette()
    stories = {
        "choose-route": choose_route,
        "rule-matching": rule_matching,
        "backend-isolation": backend_isolation,
        "latency-monitoring": latency_monitoring,
        "history-memory": history_memory,
        "transfer-guards": transfer_guards,
        "safe-reload": safe_reload,
        "route-diagnostics": route_diagnostics,
        "startup-banner": startup_banner,
    }
    if options.only:
        unknown = set(options.only) - stories.keys()
        if unknown:
            parser.error("Unknown animation: " + ", ".join(sorted(unknown)))
        stories = {name: render for name, render in stories.items() if name in options.only}
    for name, render in stories.items():
        frames = [render(index / FRAME_COUNT).quantize(palette=shared_palette, dither=Image.Dither.NONE) for index in range(FRAME_COUNT)]
        destination = options.output / f"{name}.gif"
        frames[0].save(destination, save_all=True, append_images=frames[1:], duration=FRAME_DURATION, loop=0, optimize=True, disposal=1)
        print(f"{destination.name}: {destination.stat().st_size / 1024:.0f} KiB")


if __name__ == "__main__":
    main()
