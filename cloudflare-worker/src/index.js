import PostalMime from "postal-mime";

// L1 规则初筛关键词：命中任一关键词才进入大模型解析，避免消耗无关 Token
const RECRUIT_KEYWORDS = [
  "面试",
  "笔试",
  "测评",
  "性格测试",
  "心理测试",
  "邀约",
  "Offer",
  "offer",
  "录用",
  "在线测试",
  "牛客",
  "赛码",
  "北森",
  "Moka",
  "腾讯会议",
];

/**
 * 将 HTML 正文转换为纯文本
 */
function stripHtml(html) {
  if (!html) return "";
  return html
    .replace(/<style[\s\S]*?<\/style>/gi, " ")
    .replace(/<script[\s\S]*?<\/script>/gi, " ")
    .replace(/<[^>]+>/g, " ")
    .replace(/&nbsp;/gi, " ")
    .replace(/\s+/g, " ")
    .trim();
}

/**
 * 调用兼容 OpenAI 格式的大模型接口，抽取结构化面试/笔试/测评事件
 */
async function extractEventWithLLM(env, subject, sender, dateHeader, bodyText) {
  const systemPrompt = `你是求职邮件解析助手。请严格提取面试、笔试、测评或 Offer 关键事件，仅返回合法 JSON，不要附带任何额外说明或 Markdown 标记。
如果邮件与求职面试、笔试、在线测评、Offer 无关，返回：{"is_recruit_event": false}
如果相关，返回：
{
  "is_recruit_event": true,
  "company": "公司名称",
  "position": "岗位名称，未知填待定",
  "event_type": "面试 | 笔试 | 测评 | Offer",
  "round": "具体轮次或类型，如 一面 / 二面 / HR面 / 统一笔试 / 性格测评",
  "start_time": "ISO8601东八区时间，例如 2026-12-18T14:00:00+08:00；无固定开始时间填 null",
  "end_time": "ISO8601东八区时间，默认在开始时间后加 1 小时；无固定时间填 null",
  "deadline": "ISO8601东八区时间（适用于测评截止或预约截止时间）；无则填 null",
  "location_or_url": "会议链接、笔试/测评入口 URL 或线下面试地址，无则空字符串",
  "access_code": "会议号、房间口令或准考证号，无则空字符串",
  "summary": "20字以内核心备注"
}
时间换算规则：当邮件出现“明天/本周五/48小时内/72小时内”等相对时间时，必须严格以邮件发送时间 [${dateHeader}] 为基准，统一输出 +08:00 时区的 ISO8601 时间。`;

  const baseUrl = (env.LLM_BASE_URL || "https://api.deepseek.com/v1").replace(/\/$/, "");
  const resp = await fetch(`${baseUrl}/chat/completions`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${env.LLM_API_KEY}`,
    },
    body: JSON.stringify({
      model: env.LLM_MODEL || "deepseek-chat",
      temperature: 0,
      response_format: { type: "json_object" },
      messages: [
        { role: "system", content: systemPrompt },
        {
          role: "user",
          content: `发件人: ${sender}\n主题: ${subject}\n发送时间: ${dateHeader}\n正文:\n${bodyText.slice(0, 4000)}`,
        },
      ],
    }),
  });

  if (!resp.ok) {
    throw new Error(`LLM 接口返回异常状态: ${resp.status}`);
  }
  const data = await resp.json();
  const content = data?.choices?.[0]?.message?.content || "{}";
  return JSON.parse(content);
}

/**
 * 通过 ntfy 向荣耀/小米手机发送高优先级推送提醒（采用 JSON 根端点以完整支持中文标题）
 */
async function sendMobilePush(env, event, isUpdate) {
  if (!env.NTFY_TOPIC_URL) return;

  const parsedUrl = new URL(env.NTFY_TOPIC_URL);
  const topic = parsedUrl.pathname.replace(/^\/+/, "");
  const rootEndpoint = `${parsedUrl.origin}/`;

  const tag = isUpdate ? "[时间变更]" : "[新提醒]";
  const when = event.start_time || event.deadline || "时间待定";
  const title = `${tag} ${event.company} · ${event.event_type}`;
  const lines = [
    `岗位: ${event.position} (${event.round})`,
    `时间: ${when}`,
  ];
  if (event.access_code) lines.push(`口令/会议号: ${event.access_code}`);
  if (event.location_or_url) lines.push(`入口: ${event.location_or_url}`);
  if (event.summary) lines.push(`备注: ${event.summary}`);

  await fetch(rootEndpoint, {
    method: "POST",
    headers: { "Content-Type": "application/json; charset=utf-8" },
    body: JSON.stringify({
      topic,
      title,
      message: lines.join("\n"),
      priority: event.event_type === "面试" ? 4 : 3,
      tags: [event.event_type === "测评" ? "warning" : "calendar"],
    }),
  });
}

/**
 * 合并并持久化单条求职事件到 KV，同时完成去重、变更比对与排序
 */
async function upsertEventToKV(env, extracted) {
  const rawList = (await env.EVENTS_KV.get("events_list", "json")) || [];
  const rawKey = `${extracted.company}_${extracted.event_type}_${extracted.round || "默认"}`;
  const eventId = rawKey.replace(/[^\p{L}\p{N}_-]/gu, "_");
  const nowIso = new Date().toISOString();

  const existingIdx = rawList.findIndex((item) => item.id === eventId);
  const isUpdate = existingIdx !== -1;
  const prev = isUpdate ? rawList[existingIdx] : null;

  const record = {
    id: eventId,
    company: extracted.company || "未知公司",
    position: extracted.position || "待定",
    event_type: extracted.event_type || "面试",
    round: extracted.round || "通知",
    start_time: extracted.start_time || null,
    end_time: extracted.end_time || null,
    deadline: extracted.deadline || null,
    location_or_url: extracted.location_or_url || "",
    access_code: extracted.access_code || "",
    summary: extracted.summary || "",
    status: prev?.status || "pending",
    updated_at: nowIso,
  };

  // 若核心内容与时间完全未变，直接跳过覆盖与重复推送
  const unchanged =
    prev !== null &&
    prev.start_time === record.start_time &&
    prev.end_time === record.end_time &&
    prev.deadline === record.deadline &&
    prev.location_or_url === record.location_or_url &&
    prev.access_code === record.access_code &&
    prev.summary === record.summary;

  if (unchanged) {
    return { record: prev, isUpdate: false, unchanged: true };
  }

  // 若时间或链接发生变更，重新激活为待办提醒
  if (isUpdate) {
    record.status = "pending";
    rawList[existingIdx] = record;
  } else {
    rawList.push(record);
  }

  // 按目标时间升序排列，保留最近 120 条记录
  rawList.sort((a, b) => {
    const ta = new Date(a.start_time || a.deadline || a.updated_at).getTime();
    const tb = new Date(b.start_time || b.deadline || b.updated_at).getTime();
    return ta - tb;
  });

  await env.EVENTS_KV.put("events_list", JSON.stringify(rawList.slice(-120)));
  return { record, isUpdate, unchanged: false };
}

/**
 * 零大模型依赖的纯规则+正则抽取器（当未配置 LLM_API_KEY 时自动启用）
 */
function extractEventByRegex(subject, sender, dateHeader, bodyText) {
  const fullText = `${subject}\n${bodyText}`;

  // 1. 判定事件类型
  let eventType = "面试";
  if (/Offer|录用通知|录用意向/i.test(fullText)) {
    eventType = "Offer";
  } else if (/测评|性格测试|心理测试|胜任力/i.test(fullText)) {
    eventType = "测评";
  } else if (/笔试|机试|在线考试|在线测试/i.test(fullText)) {
    eventType = "笔试";
  }

  // 2. 提取公司名：优先匹配主题中的【公司】或 [公司]，否则回退到发件人名称/域名
  let company = "";
  const bracketMatch = subject.match(/[【\[]([^【】\[\]]{2,20})[】\]]/);
  if (bracketMatch && !/面试|笔试|测评|通知|邀请|校招|社招/.test(bracketMatch[1])) {
    company = bracketMatch[1].trim();
  }
  if (!company) {
    const senderNameMatch = sender.match(/^([^<@]{2,20})/);
    if (senderNameMatch) {
      company = senderNameMatch[1].replace(/["']/g, "").trim();
    }
  }
  if (!company) {
    const domainMatch = sender.match(/@([a-zA-Z0-9-]+)\./);
    company = domainMatch ? domainMatch[1] : "未知公司";
  }

  // 3. 提取轮次
  const roundMatch = fullText.match(/(一面|二面|三面|四面|终面|HR面|技术面|主管面|统一笔试|在线笔试|在线测评)/);
  const round = roundMatch ? roundMatch[1] : `${eventType}通知`;

  // 4. 提取绝对时间或相对截止时间（默认按东八区 +08:00 处理）
  const baseDate = new Date(dateHeader || Date.now());
  const baseYear = Number.isNaN(baseDate.getTime()) ? new Date().getFullYear() : baseDate.getFullYear();
  let startTime = null;
  let endTime = null;
  let deadline = null;

  const pad = (n) => String(n).padStart(2, "0");
  const fullDateMatch = fullText.match(/(20\d{2})[-年/.](\d{1,2})[-月/.](\d{1,2})[日号]?\s*(?:周[一二三四五六日天]\s*)?(上午|下午|晚上)?\s*(\d{1,2})[:：点时](\d{1,2})?/);
  const shortDateMatch = !fullDateMatch
    ? fullText.match(/(\d{1,2})月(\d{1,2})[日号]?\s*(?:周[一二三四五六日天]\s*)?(上午|下午|晚上)?\s*(\d{1,2})[:：点时](\d{1,2})?/)
    : null;

  if (fullDateMatch || shortDateMatch) {
    const y = fullDateMatch ? Number(fullDateMatch[1]) : baseYear;
    const m = Number(fullDateMatch ? fullDateMatch[2] : shortDateMatch[1]);
    const d = Number(fullDateMatch ? fullDateMatch[3] : shortDateMatch[2]);
    const meridiem = fullDateMatch ? fullDateMatch[4] : shortDateMatch[3];
    let hh = Number(fullDateMatch ? fullDateMatch[5] : shortDateMatch[4]);
    const mm = Number((fullDateMatch ? fullDateMatch[6] : shortDateMatch[5]) || 0);

    if ((meridiem === "下午" || meridiem === "晚上") && hh < 12) hh += 12;
    const startIso = `${y}-${pad(m)}-${pad(d)}T${pad(hh)}:${pad(mm)}:00+08:00`;
    const startMs = new Date(startIso).getTime();
    if (!Number.isNaN(startMs)) {
      if (eventType === "测评") {
        deadline = startIso;
      } else {
        startTime = startIso;
        // 计算东八区结束时间（默认 +1 小时）
        const endDate = new Date(startMs + 3600_000 + 8 * 3600_000);
        endTime = `${endDate.getUTCFullYear()}-${pad(endDate.getUTCMonth() + 1)}-${pad(endDate.getUTCDate())}T${pad(endDate.getUTCHours())}:${pad(endDate.getUTCMinutes())}:00+08:00`;
      }
    }
  } else {
    // 匹配“48小时内 / 72小时内 / 3天内”相对截止时间
    const relHoursMatch = fullText.match(/(\d{1,3})\s*(?:个)?小时内/);
    const relDaysMatch = !relHoursMatch ? fullText.match(/(\d{1,2})\s*[天日]内/) : null;
    const addMs = relHoursMatch
      ? Number(relHoursMatch[1]) * 3600_000
      : relDaysMatch
        ? Number(relDaysMatch[1]) * 86400_000
        : 0;
    if (addMs > 0 && !Number.isNaN(baseDate.getTime())) {
      const ddlDate = new Date(baseDate.getTime() + addMs + 8 * 3600_000);
      deadline = `${ddlDate.getUTCFullYear()}-${pad(ddlDate.getUTCMonth() + 1)}-${pad(ddlDate.getUTCDate())}T${pad(ddlDate.getUTCHours())}:${pad(ddlDate.getUTCMinutes())}:00+08:00`;
    }
  }

  // 5. 提取会议号/口令/准考证号
  const codeMatch = fullText.match(/(?:会议号|房间号|口令|密码|准考证号|验证码|考试码)[：:\s#]*([A-Za-z0-9-]{4,24})/);
  const accessCode = codeMatch ? codeMatch[1] : "";

  // 6. 提取会议或作答链接（排除退订/静态图片链接）
  const urls = fullText.match(/https?:\/\/[^\s<>"')]+/g) || [];
  const targetUrl =
    urls.find((u) => !/\.(png|jpg|jpeg|gif|svg|css|js)(\?|$)/i.test(u) && !/unsubscribe/i.test(u)) || "";

  return {
    is_recruit_event: true,
    company,
    position: "待确认",
    event_type: eventType,
    round,
    start_time: startTime,
    end_time: endTime,
    deadline,
    location_or_url: targetUrl,
    access_code: accessCode,
    summary: subject.slice(0, 24),
  };
}

/**
 * 统一处理单封邮件文本的过滤、解析、入库与推送
 */
async function processRecruitEmail(env, ctx, { subject, sender, dateHeader, plainBody }) {
  const snippet = `${subject} ${plainBody.slice(0, 1000)}`;
  if (!RECRUIT_KEYWORDS.some((kw) => snippet.includes(kw))) {
    return { skipped: true, reason: "未命中关键词" };
  }

  let extracted = null;
  if (env.LLM_API_KEY) {
    try {
      extracted = await extractEventWithLLM(env, subject, sender, dateHeader, plainBody);
    } catch {
      extracted = extractEventByRegex(subject, sender, dateHeader, plainBody);
    }
  } else {
    extracted = extractEventByRegex(subject, sender, dateHeader, plainBody);
  }

  if (!extracted || !extracted.is_recruit_event) {
    return { skipped: true, reason: "判定非求职关键事件" };
  }

  const { record, isUpdate, unchanged } = await upsertEventToKV(env, extracted);
  if (!unchanged) {
    if (ctx?.waitUntil) {
      ctx.waitUntil(sendMobilePush(env, record, isUpdate));
    } else {
      await sendMobilePush(env, record, isUpdate);
    }
  }
  return { skipped: false, unchanged, record, isUpdate };
}

/**
 * 将 ISO8601 时间字符串格式化为 iCalendar UTC 格式 (YYYYMMDDTHHMMSSZ)
 */
function toIcsUtcTime(isoStr) {
  if (!isoStr) return null;
  const date = new Date(isoStr);
  if (Number.isNaN(date.getTime())) return null;
  return date.toISOString().replace(/[-:]/g, "").replace(/\.\d{3}Z$/, "Z");
}

/**
 * 构建标准 iCalendar (.ics) 日历订阅内容，供荣耀/小米系统日历直接订阅
 */
function buildIcsCalendar(events) {
  const lines = [
    "BEGIN:VCALENDAR",
    "VERSION:2.0",
    "PRODID:-//InterviewReminder//163Mail//CN",
    "X-WR-CALNAME:求职面试笔试提醒",
    "X-WR-TIMEZONE:Asia/Shanghai",
    "REFRESH-INTERVAL;VALUE=DURATION:PT15M",
  ];

  for (const ev of events) {
    if (ev.status === "done") continue;

    let startIso = ev.start_time;
    let endIso = ev.end_time;
    // 测评类仅有截止时间时，生成截止前 2 小时的提醒日程块
    if (!startIso && ev.deadline) {
      const ddlMs = new Date(ev.deadline).getTime();
      if (!Number.isNaN(ddlMs)) {
        startIso = new Date(ddlMs - 2 * 3600 * 1000).toISOString();
        endIso = ev.deadline;
      }
    }

    const dtStart = toIcsUtcTime(startIso);
    const dtEnd = toIcsUtcTime(endIso || startIso);
    if (!dtStart || !dtEnd) continue;

    const desc = [
      `岗位: ${ev.position}`,
      `轮次: ${ev.round}`,
      ev.access_code ? `口令/会议号: ${ev.access_code}` : "",
      ev.location_or_url ? `链接/地址: ${ev.location_or_url}` : "",
      ev.summary ? `备注: ${ev.summary}` : "",
    ]
      .filter(Boolean)
      .join("\\n");

    lines.push(
      "BEGIN:VEVENT",
      `UID:${ev.id}@interview-reminder`,
      `DTSTAMP:${toIcsUtcTime(ev.updated_at || new Date().toISOString())}`,
      `DTSTART:${dtStart}`,
      `DTEND:${dtEnd}`,
      `SUMMARY:[${ev.event_type}] ${ev.company} - ${ev.round}`,
      `DESCRIPTION:${desc}`,
      `LOCATION:${ev.location_or_url || ""}`,
      "BEGIN:VALARM",
      "TRIGGER:-P1D",
      "ACTION:DISPLAY",
      `DESCRIPTION:${ev.company} ${ev.event_type} 明天开始`,
      "END:VALARM",
      "BEGIN:VALARM",
      "TRIGGER:-PT30M",
      "ACTION:DISPLAY",
      `DESCRIPTION:${ev.company} ${ev.event_type} 30分钟后开始`,
      "END:VALARM",
      "END:VEVENT"
    );
  }

  lines.push("END:VCALENDAR");
  return lines.join("\r\n");
}

/**
 * 校验请求携带的 API Token
 */
function isAuthorized(request, env) {
  if (!env.API_TOKEN) return false;
  const url = new URL(request.url);
  const queryToken = url.searchParams.get("token");
  const authHeader = request.headers.get("Authorization") || "";
  const bearerToken = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";
  return queryToken === env.API_TOKEN || bearerToken === env.API_TOKEN;
}

export default {
  /**
   * Cloudflare Email Routing 入站回调
   */
  async email(message, env, ctx) {
    const parsed = await PostalMime.parse(message.raw);
    const subject = parsed.subject || "";
    const sender = parsed.from?.address || message.from || "";
    const dateHeader = parsed.date || new Date().toUTCString();
    const plainBody = parsed.text || stripHtml(parsed.html);

    await processRecruitEmail(env, ctx, { subject, sender, dateHeader, plainBody });
  },

  /**
   * HTTP 接口：服务手机 App、桌面小组件、日历订阅与 163 垃圾箱补漏上报
   */
  async fetch(request, env, ctx) {
    const url = new URL(request.url);

    if (url.pathname === "/health") {
      return Response.json({ ok: true, service: "interview-reminder-worker" });
    }

    if (!isAuthorized(request, env)) {
      return new Response("Unauthorized", { status: 401 });
    }

    const events = (await env.EVENTS_KV.get("events_list", "json")) || [];

    // 1. 获取全量事件 JSON（供手机 App 与 Glance 桌面小组件读取）
    if (url.pathname === "/events.json" && request.method === "GET") {
      return new Response(JSON.stringify(events), {
        headers: { "Content-Type": "application/json; charset=utf-8" },
      });
    }

    // 2. 获取 iCalendar 订阅流（供荣耀/小米日历订阅）
    if (url.pathname === "/calendar.ics" && request.method === "GET") {
      return new Response(buildIcsCalendar(events), {
        headers: {
          "Content-Type": "text/calendar; charset=utf-8",
          "Cache-Control": "no-cache, max-age=60",
        },
      });
    }

    // 3. 标记事件已完成或恢复待办
    if (url.pathname === "/events/status" && request.method === "POST") {
      const { id, status } = await request.json();
      const targetStatus = status === "done" ? "done" : "pending";
      const updated = events.map((ev) => (ev.id === id ? { ...ev, status: targetStatus } : ev));
      await env.EVENTS_KV.put("events_list", JSON.stringify(updated));
      return Response.json({ ok: true });
    }

    // 4. 补漏写入接口：接收来自 163 IMAP 补漏脚本上报的垃圾箱/订阅箱邮件
    if (url.pathname === "/events/ingest" && request.method === "POST") {
      const payload = await request.json();
      const result = await processRecruitEmail(env, ctx, {
        subject: payload.subject || "",
        sender: payload.sender || "",
        dateHeader: payload.dateHeader || new Date().toUTCString(),
        plainBody: payload.plainBody || "",
      });
      return Response.json({ ok: true, ...result });
    }

    return new Response("Not Found", { status: 404 });
  },
};
