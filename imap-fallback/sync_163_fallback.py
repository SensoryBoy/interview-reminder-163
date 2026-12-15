import email
from email.header import decode_header
import json
import os
from pathlib import Path
import re
from imapclient import IMAPClient
import requests

# 需要重点补漏扫描的 163 邮箱文件夹（163 免费版自动转发会漏掉垃圾箱与订阅邮件）
TARGET_FOLDER_HINTS = ("INBOX", "Junk", "垃圾邮件", "订阅邮件", "广告邮件")
RECRUIT_KEYWORDS = ("面试", "笔试", "测评", "性格测试", "邀约", "Offer", "offer", "录用", "牛客", "赛码")
STATE_FILE = Path(__file__).with_name(".processed_uids.json")


def decode_mime_str(raw_value: str) -> str:
    """解码 MIME 编码的邮件主题或发件人字符串"""
    if not raw_value:
        return ""
    parts = decode_header(raw_value)
    decoded = []
    for content, charset in parts:
        if isinstance(content, bytes):
            decoded.append(content.decode(charset or "utf-8", errors="replace"))
        else:
            decoded.append(content)
    return "".join(decoded)


def extract_plain_body(msg: email.message.Message) -> str:
    """优先提取邮件纯文本正文，若仅存在 HTML 则剥离标签"""
    plain_parts = []
    html_parts = []

    if msg.is_multipart():
        for part in msg.walk():
            content_type = part.get_content_type()
            disposition = str(part.get("Content-Disposition", ""))
            if "attachment" in disposition:
                continue
            payload = part.get_payload(decode=True)
            if not payload:
                continue
            charset = part.get_content_charset() or "utf-8"
            text = payload.decode(charset, errors="replace")
            if content_type == "text/plain":
                plain_parts.append(text)
            elif content_type == "text/html":
                html_parts.append(text)
    else:
        payload = msg.get_payload(decode=True)
        if payload:
            charset = msg.get_content_charset() or "utf-8"
            text = payload.decode(charset, errors="replace")
            if msg.get_content_type() == "text/html":
                html_parts.append(text)
            else:
                plain_parts.append(text)

    if plain_parts:
        return "\n".join(plain_parts).strip()

    raw_html = "\n".join(html_parts)
    cleaned = re.sub(r"<(style|script)[^>]*>.*?</\1>", " ", raw_html, flags=re.I | re.S)
    cleaned = re.sub(r"<[^>]+>", " ", cleaned)
    return re.sub(r"\s+", " ", cleaned).strip()


def load_processed_uids() -> set[str]:
    """加载已上报的文件夹+UID 记录，防止重复触发"""
    if not STATE_FILE.exists():
        return set()
    try:
        return set(json.loads(STATE_FILE.read_text(encoding="utf-8")))
    except Exception:
        return set()


def save_processed_uids(uids: set[str]) -> None:
    """保存已处理 UID 记录（仅保留最近 1000 条）"""
    trimmed = sorted(uids)[-1000:]
    STATE_FILE.write_text(json.dumps(trimmed, ensure_ascii=False, indent=2), encoding="utf-8")


def sync_163_fallback(
    email_user: str,
    auth_code: str,
    worker_url: str,
    api_token: str,
    recent_limit: int = 20,
) -> None:
    """连接 163 IMAP 扫描垃圾箱/订阅箱并将漏网招聘邮件上报至 Cloudflare Worker"""
    processed = load_processed_uids()
    ingest_endpoint = f"{worker_url.rstrip('/')}/events/ingest"

    with IMAPClient("imap.163.com", port=993, ssl=True) as server:
        server.login(email_user, auth_code)
        # 必须发送 RFC 2971 ID 指令，否则 163 会报错 Unsafe Login
        server.id_({
            "name": "InterviewFallbackSync",
            "version": "1.0.0",
            "vendor": "personal",
        })

        available_folders = [name for _, _, name in server.list_folders()]
        scan_folders = [
            f for f in available_folders
            if any(hint.lower() in f.lower() for hint in TARGET_FOLDER_HINTS)
        ]

        for folder in scan_folders:
            try:
                server.select_folder(folder, readonly=True)
            except Exception as exc:
                print(f"[跳过] 无法打开文件夹 {folder}: {exc}")
                continue

            uids = server.search(["ALL"])
            target_uids = uids[-recent_limit:] if len(uids) > recent_limit else uids
            unseen_keys = [uid for uid in target_uids if f"{folder}:{uid}" not in processed]
            if not unseen_keys:
                continue

            fetched = server.fetch(unseen_keys, ["RFC822"])
            for uid in unseen_keys:
                key = f"{folder}:{uid}"
                msg = email.message_from_bytes(fetched[uid][b"RFC822"])
                subject = decode_mime_str(msg.get("Subject", ""))
                sender = decode_mime_str(msg.get("From", ""))
                date_header = msg.get("Date", "")
                plain_body = extract_plain_body(msg)

                snippet = f"{subject} {plain_body[:800]}"
                if any(kw in snippet for kw in RECRUIT_KEYWORDS):
                    resp = requests.post(
                        ingest_endpoint,
                        headers={
                            "Authorization": f"Bearer {api_token}",
                            "Content-Type": "application/json",
                        },
                        json={
                            "subject": subject,
                            "sender": sender,
                            "dateHeader": date_header,
                            "plainBody": plain_body,
                        },
                        timeout=30,
                    )
                    print(f"[上报] {folder} | {subject} -> HTTP {resp.status_code}")

                processed.add(key)

    save_processed_uids(processed)


if __name__ == "__main__":
    # 通过环境变量读取配置，避免硬编码敏感凭据
    EMAIL_USER = os.environ["MAIL_163_USER"]
    AUTH_CODE = os.environ["MAIL_163_AUTH_CODE"]
    WORKER_URL = os.environ["WORKER_BASE_URL"]
    API_TOKEN = os.environ["WORKER_API_TOKEN"]

    sync_163_fallback(EMAIL_USER, AUTH_CODE, WORKER_URL, API_TOKEN)
