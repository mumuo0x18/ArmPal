#!/usr/bin/env python3
"""把空间截图加成片头、片尾和底部说明。ffmpeg 没有 drawtext。"""
import os
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "docs", "video", "frames-1.0.0")
OUT = os.path.join(ROOT, "docs", "video", "build-1.0.0")
FONT = "/System/Library/Fonts/STHeiti Medium.ttc"
os.makedirs(OUT, exist_ok=True)


def font(size):
    return ImageFont.truetype(FONT, size)


def card(name, line1, line2):
    img = Image.new("RGB", (1920, 1080), (20, 23, 29))
    d = ImageDraw.Draw(img)
    f1, f2 = font(78), font(40)
    b1 = d.textbbox((0, 0), line1, font=f1)
    b2 = d.textbbox((0, 0), line2, font=f2)
    d.text(((1920 - (b1[2] - b1[0])) / 2, 430), line1, font=f1, fill=(247, 248, 250))
    d.text(((1920 - (b2[2] - b2[0])) / 2, 560), line2, font=f2, fill=(184, 192, 204))
    img.save(os.path.join(OUT, name), quality=92)


def caption(src_name, dst_name, text):
    img = Image.open(os.path.join(SRC, src_name)).convert("RGB")
    img = img.resize((1920, 1080))
    d = ImageDraw.Draw(img, "RGBA")
    d.rectangle([0, 960, 1920, 1080], fill=(20, 23, 29, 220))
    d.text((48, 992), text, font=font(40), fill=(247, 248, 250, 255))
    img.convert("RGB").save(os.path.join(OUT, dst_name), quality=90)


card("title.jpg", "臂伴 ArmPal", "2026-11-28 模拟器画面,不是连续录像")
caption("01-done.png", "s1.jpg", "两组成了。演示次数不写入今天和本周")
caption("02-confirm.png", "s2.jpg", "重新开始要再点一次,避免误触")
caption("03-restart.png", "s3.jpg", "确认之后,这一场从头计")
caption("04-low.png", "s4.jpg", "故意不够。提示再抬高,这一下不计次")
caption("05-good.png", "s5.jpg", "达标才会记一次")
caption("06-pause.png", "s6.jpg", "点暂停之后,计次停住")
card("end.jpg", "数据只在本机", "不替代医疗建议。真机项还没验")
print("captioned", len(os.listdir(OUT)))
