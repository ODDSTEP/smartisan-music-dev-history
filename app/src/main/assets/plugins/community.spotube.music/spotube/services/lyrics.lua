local constants = require("spotube.core.constants")
local http = require("spotube.core.http")

local lyrics_service = {}

-- 边界完全安全的 substring，防止 lua_dardo_plus 在 start > len 时向 Dart 传递越界索引导致 RangeError
local raw_string_sub = string.sub
local function safe_sub(s, i, j)
  if not s then return "" end
  local len = string.len(s)
  if len == 0 then return "" end

  if i < 0 then i = len + i + 1 end
  if j and j < 0 then j = len + j + 1 end

  if i < 1 then i = 1 end
  if i > len then return "" end
  if j and j < i then return "" end
  if j and j > len then j = len end

  if j then
    return raw_string_sub(s, i, j)
  else
    return raw_string_sub(s, i)
  end
end

local function url_encode(str)
  if not str or str == "" then return "" end
  if _url_encode then
    local ok, res = pcall(_url_encode, str)
    if ok and res then return res end
  end
  if host and host.url_encode then
    local ok, res = pcall(host.url_encode, str)
    if ok and res then return res end
  end
  -- 纯安全字符表逐字节编码，不依赖 Dart RegExp 翻译
  local buf = {}
  for i = 1, string.len(str) do
    local b = string.byte(str, i)
    if (b >= 48 and b <= 57) or (b >= 65 and b <= 90) or (b >= 97 and b <= 122) or b == 45 or b == 46 or b == 95 or b == 126 then
      table.insert(buf, string.char(b))
    else
      table.insert(buf, string.format("%%%02X", b))
    end
  end
  return table.concat(buf, "")
end

-- 提取首要歌手（纯子串查找与截断，完全杜绝 Dart RegExp 解析错误）
local function get_primary_artist(artist_str)
  if not artist_str or artist_str == "" then return "" end
  local s = tostring(artist_str)
  for _, sep in ipairs({",", ";", "/", "&", "、"}) do
    local p = string.find(s, sep, 1, true)
    if p then
      s = safe_sub(s, 1, p - 1)
    end
  end
  for _, term in ipairs({" feat", " ft", " Feat", " Ft"}) do
    local p = string.find(s, term, 1, true)
    if p then
      s = safe_sub(s, 1, p - 1)
    end
  end
  local fb = 1
  local lb = string.len(s)
  while fb <= lb and string.byte(s, fb) <= 32 do fb = fb + 1 end
  while lb >= fb and string.byte(s, lb) <= 32 do lb = lb - 1 end
  return (fb <= lb) and safe_sub(s, fb, lb) or s
end

-- 纯字节切分文本行 (宿主 lua_dardo_plus 的 gmatch 实现有缺陷，严禁使用)
local function split_text_lines(text)
  local lines = {}
  if not text or text == "" then return lines end
  local len = string.len(text)
  local start = 1
  local i = 1
  while i <= len do
    local b = string.byte(text, i)
    if b == 10 or b == 13 then
      if i > start then
        table.insert(lines, string.sub(text, start, i - 1))
      end
      if b == 13 and i < len and string.byte(text, i + 1) == 10 then
        i = i + 1
      end
      start = i + 1
    end
    i = i + 1
  end
  if start <= len then
    table.insert(lines, string.sub(text, start, len))
  end
  return lines
end

-- 清洗歌曲标题（纯子串查找与截断，完全杜绝 Dart RegExp 解析错误）
local function get_clean_title(title_str)
  if not title_str or title_str == "" then return "" end
  local s = tostring(title_str)

  -- 剥离 [feat...], [ft...], [remaster...]
  local b1 = string.find(s, "[", 1, true)
  if b1 then
    local b2 = string.find(s, "]", b1 + 1, true)
    if b2 then
      local inside = string.lower(safe_sub(s, b1 + 1, b2 - 1))
      if string.find(inside, "feat", 1, true) or string.find(inside, "ft", 1, true) or string.find(inside, "remaster", 1, true) then
        s = safe_sub(s, 1, b1 - 1) .. safe_sub(s, b2 + 1)
      end
    end
  end

  -- 剥离 (feat...), (ft...), (remaster...)
  local p1 = string.find(s, "(", 1, true)
  if p1 then
    local p2 = string.find(s, ")", p1 + 1, true)
    if p2 then
      local inside = string.lower(safe_sub(s, p1 + 1, p2 - 1))
      if string.find(inside, "feat", 1, true) or string.find(inside, "ft", 1, true) or string.find(inside, "remaster", 1, true) then
        s = safe_sub(s, 1, p1 - 1) .. safe_sub(s, p2 + 1)
      end
    end
  end

  -- 剥离 - Remastered... 或 - feat...
  local dash = string.find(s, " - ", 1, true)
  if dash then
    local after = string.lower(safe_sub(s, dash + 3))
    if string.find(after, "remaster", 1, true) or string.find(after, "feat", 1, true) then
      s = safe_sub(s, 1, dash - 1)
    end
  end

  -- 首尾 trim
  local fb = 1
  local lb = string.len(s)
  while fb <= lb and string.byte(s, fb) <= 32 do fb = fb + 1 end
  while lb >= fb and string.byte(s, lb) <= 32 do lb = lb - 1 end
  return (fb <= lb) and safe_sub(s, fb, lb) or s
end

-- 解析标准 LRC 文本为带有高精度时间轴的行 (对齐 Lazer MusicLyricLine 要求: text 与 startMs)
local function parse_lrc(raw_lrc)
  if not raw_lrc or raw_lrc == "" then return {} end
  local ok, res = pcall(function()
    local lines = {}

    for _, line in ipairs(split_text_lines(raw_lrc)) do
      local line_len = string.len(line)
      if line_len >= 3 and safe_sub(line, 1, 1) == "[" then
        local rightBracket = string.find(line, "]", 2, true)
        if rightBracket and rightBracket > 2 then
          local timePart = safe_sub(line, 2, rightBracket - 1)
          local colonPos = string.find(timePart, ":", 1, true)
          if colonPos and colonPos > 1 then
            local minStr = safe_sub(timePart, 1, colonPos - 1)
            local min = tonumber(minStr)
            if min then
              local rest = safe_sub(timePart, colonPos + 1)
              local dotPos = string.find(rest, ".", 1, true) or string.find(rest, ":", 1, true)
              local sec, ms = 0, 0
              if dotPos then
                sec = tonumber(safe_sub(rest, 1, dotPos - 1)) or 0
                local msStr = safe_sub(rest, dotPos + 1)
                local msVal = tonumber(msStr) or 0
                local msLen = string.len(msStr)
                if msLen == 2 then
                  msVal = msVal * 10
                elseif msLen == 1 then
                  msVal = msVal * 100
                end
                ms = msVal
              else
                sec = tonumber(rest) or 0
              end
              local startMs = min * 60000 + sec * 1000 + ms
              local cleanText = ""
              if rightBracket < line_len then
                local text = safe_sub(line, rightBracket + 1)
                local firstNonSpace = 1
                local lastNonSpace = string.len(text)
                while firstNonSpace <= lastNonSpace and string.byte(text, firstNonSpace) <= 32 do
                  firstNonSpace = firstNonSpace + 1
                end
                while lastNonSpace >= firstNonSpace and string.byte(text, lastNonSpace) <= 32 do
                  lastNonSpace = lastNonSpace - 1
                end
                if lastNonSpace >= firstNonSpace then
                  cleanText = safe_sub(text, firstNonSpace, lastNonSpace)
                end
              end
              table.insert(lines, {
                text = cleanText,
                startMs = startMs,
                time = startMs
              })
            end
          end
        end
      end
    end

    return lines
  end)

  if ok and res then return res end
  return {}
end

--- 从 LRCLib 抓取高精度同步歌词 (100% 对齐 Spotube 官方内置 RealLRCLibLyricsAPI 实现)
function lyrics_service.get_lyrics(title, artist, album, duration_s, log_step)
  if log_step then
    pcall(log_step, "lrclib_0_entry", {
      title = tostring(title),
      artist = tostring(artist),
      duration = tostring(duration_s)
    })
  end

  local function log(msg, data)
    if log_step then
      pcall(log_step, "lrclib_" .. msg, data)
    end
  end

  if not title or string.len(title) == 0 then
    log("no_title", {})
    return nil
  end

  local headers = {
    ["User-Agent"] = "Spotube/v6.0.0 (https://github.com/KRTirtho/spotube)"
  }

  local primary_artist = get_primary_artist(artist)
  local clean_title = get_clean_title(title)
  local query_title = (clean_title and clean_title ~= "") and clean_title or title

  log("query_prep", {
    query_title = query_title,
    primary_artist = primary_artist,
    clean_title = clean_title,
    duration_s = duration_s
  })

  -- 艺人兼容性严格判定：杜绝跨歌手误套用同名歌词
  local function is_artist_compatible(cand_artist, target_artist)
    if not target_artist or target_artist == "" then return true end
    if not cand_artist or cand_artist == "" then return false end
    local c = string.lower(tostring(cand_artist))
    local t = string.lower(tostring(target_artist))
    return string.find(c, t, 1, true) ~= nil or string.find(t, c, 1, true) ~= nil
  end

  -- 时长偏差熔断：候选与原曲时长相差过大时直接丢弃，避免同名不同版本误匹配
  local function duration_mismatch(cand, target_s)
    local t = tonumber(target_s)
    local c = tonumber(cand and cand.duration)
    if not t or t <= 0 or not c or c <= 0 then return false end
    local diff = math.abs(c - t)
    return diff > 35 and (diff / t) > 0.18
  end

  -- 缺少歌手信息时严禁盲搜：宁可无歌词，也绝不把同名他人歌词写进宿主缓存
  if not primary_artist or primary_artist == "" then
    log("skip_no_artist", {})
    return nil
  end

  -- 宿主 lyrics 回调只有 10 秒预算：后续阶段超时前主动收手，避免插件被重启
  local started_at = 0
  if host and type(host.now) == "function" then
    local ok, ms = pcall(host.now)
    if ok and type(ms) == "number" then started_at = ms end
  end
  local function time_up(limit_ms)
    if started_at <= 0 or not host or type(host.now) ~= "function" then return false end
    local ok, ms = pcall(host.now)
    if not ok or type(ms) ~= "number" then return false end
    return (ms - started_at) > limit_ms
  end

  local res = nil

  -- 1. 第一阶：精确单曲匹配 /api/get (clean_title + primary_artist + duration)
  local q1 = "track_name=" .. url_encode(query_title)
  if primary_artist and string.len(primary_artist) > 0 then
    q1 = q1 .. "&artist_name=" .. url_encode(primary_artist)
  end
  if duration_s and tonumber(duration_s) and tonumber(duration_s) > 0 then
    q1 = q1 .. "&duration=" .. tostring(math.floor(tonumber(duration_s)))
  end

  local u1 = constants.HOST_LRCLIB .. "/api/get?" .. q1
  log("stage1_request", { url = u1 })
  local ok1, r1, err1 = pcall(http.get, u1, headers)
  log("stage1_response", {
    call_ok = ok1,
    is_table = (ok1 and type(r1) == "table"),
    has_synced = (ok1 and type(r1) == "table" and r1.syncedLyrics ~= nil and string.len(tostring(r1.syncedLyrics)) > 0),
    err = (not ok1 and tostring(r1)) or err1
  })
  if ok1 and r1 and type(r1) == "table" then
    if r1.instrumental == true then
      log("instrumental_identified_stage1", {})
      return { lines = {}, raw_lrc = "", source = "lrclib", synced = false, hasSynced = false, pureMusic = true }
    end
    if is_artist_compatible(r1.artistName, primary_artist) and not duration_mismatch(r1, duration_s) then
      res = r1
    else
      log("stage1_candidate_rejected", { artist = r1.artistName, duration = r1.duration })
    end
  end

  -- 2. 第二阶：若精确匹配未命中或缺少 syncedLyrics，去除 duration 再次尝试 /api/get (宽容模式)
  if (not res or not res.syncedLyrics or string.len(tostring(res.syncedLyrics)) == 0) and not time_up(4000) then
    local q2 = "track_name=" .. url_encode(query_title)
    if primary_artist and string.len(primary_artist) > 0 then
      q2 = q2 .. "&artist_name=" .. url_encode(primary_artist)
    end
    local u2 = constants.HOST_LRCLIB .. "/api/get?" .. q2
    log("stage2_request", { url = u2 })
    local ok2, r2, err2 = pcall(http.get, u2, headers)
    log("stage2_response", {
      call_ok = ok2,
      is_table = (ok2 and type(r2) == "table"),
      has_synced = (ok2 and type(r2) == "table" and r2.syncedLyrics ~= nil and string.len(tostring(r2.syncedLyrics)) > 0),
      err = (not ok2 and tostring(r2)) or err2
    })
    if ok2 and r2 and type(r2) == "table" then
      if r2.instrumental == true then
        log("instrumental_identified_stage2", {})
        return { lines = {}, raw_lrc = "", source = "lrclib", synced = false, hasSynced = false, pureMusic = true }
      end
      if is_artist_compatible(r2.artistName, primary_artist) and not duration_mismatch(r2, duration_s) then
        if r2.syncedLyrics and string.len(tostring(r2.syncedLyrics)) > 0 then
          res = r2
        elseif not res then
          res = r2
        end
      else
        log("stage2_candidate_rejected", { artist = r2.artistName, duration = r2.duration })
      end
    end
  end

  -- 3. 第三阶：若仍未命中 syncedLyrics，通过 /api/search 进行全局检索 (clean_title + primary_artist)
  if (not res or not res.syncedLyrics or string.len(tostring(res.syncedLyrics)) == 0) and not time_up(5000) then
    local search_terms = query_title .. (primary_artist ~= "" and (" " .. primary_artist) or "")
    local s_url = constants.HOST_LRCLIB .. "/api/search?q=" .. url_encode(search_terms)
    log("stage3_request", { url = s_url })
    local ok3, s_res, err3 = pcall(http.get, s_url, headers)
    log("stage3_response", {
      call_ok = ok3,
      is_table = (ok3 and type(s_res) == "table"),
      count = (ok3 and type(s_res) == "table" and #s_res) or 0,
      err = (not ok3 and tostring(s_res)) or err3
    })
    if ok3 and s_res and type(s_res) == "table" and #s_res > 0 then
      local found_synced = false
      local found_instrumental = false
      for _, it in ipairs(s_res) do
        if is_artist_compatible(it.artistName, primary_artist) and not duration_mismatch(it, duration_s) then
          if it.syncedLyrics and string.len(tostring(it.syncedLyrics)) > 0 then
            res = it
            found_synced = true
            break
          end
          if it.instrumental == true then
            found_instrumental = true
          end
        end
      end
      if not found_synced and found_instrumental and (not res or not res.plainLyrics) then
        log("instrumental_identified_stage3", {})
        return { lines = {}, raw_lrc = "", source = "lrclib", synced = false, hasSynced = false, pureMusic = true }
      end
      if not found_synced and (not res or not res.plainLyrics) then
        for _, it in ipairs(s_res) do
          if is_artist_compatible(it.artistName, primary_artist) and it.instrumental ~= true and not duration_mismatch(it, duration_s) then
            res = it
            break
          end
        end
      end
    end
  end

  -- 4. 第四阶：若检索 title + artist 仍未找到任何结果，使用 query_title 单独发起检索 (必须严格检查歌手吻合度)
  if (not res or not res.syncedLyrics or string.len(tostring(res.syncedLyrics)) == 0) and not time_up(6500) then
    local s_url2 = constants.HOST_LRCLIB .. "/api/search?q=" .. url_encode(query_title)
    log("stage4_request", { url = s_url2 })
    local ok4, s_res2, err4 = pcall(http.get, s_url2, headers)
    log("stage4_response", {
      call_ok = ok4,
      is_table = (ok4 and type(s_res2) == "table"),
      count = (ok4 and type(s_res2) == "table" and #s_res2) or 0,
      err = (not ok4 and tostring(s_res2)) or err4
    })
    if ok4 and s_res2 and type(s_res2) == "table" and #s_res2 > 0 then
      local found_instrumental4 = false
      for _, it in ipairs(s_res2) do
        -- 严格防串词：标题相同但歌手完全不一致或时长严重不符时严禁采纳
        if is_artist_compatible(it.artistName, primary_artist) and not duration_mismatch(it, duration_s) then
          if it.syncedLyrics and string.len(tostring(it.syncedLyrics)) > 0 then
            res = it
            break
          end
          if it.instrumental == true then
            found_instrumental4 = true
          end
        end
      end
      if not res and found_instrumental4 then
        log("instrumental_identified_stage4", {})
        return { lines = {}, raw_lrc = "", source = "lrclib", synced = false, hasSynced = false, pureMusic = true }
      end
    end
  end

  -- 纯音乐终审拦截
  if res and res.instrumental == true then
    return { lines = {}, raw_lrc = "", source = "lrclib", synced = false, hasSynced = false, pureMusic = true }
  end

  if not res or type(res) ~= "table" then
    log("no_result_found", {})
    return nil
  end

  local is_synced = (res.syncedLyrics ~= nil and string.len(tostring(res.syncedLyrics)) > 0)
  local raw_lrc = nil
  local lines = {}

  if is_synced then
    raw_lrc = res.syncedLyrics
    local ok_p, parsed_lines = pcall(parse_lrc, raw_lrc)
    if ok_p and type(parsed_lines) == "table" and #parsed_lines > 0 then
      lines = parsed_lines
    end
  elseif res.plainLyrics and string.len(tostring(res.plainLyrics)) > 0 then
    -- 若只有纯文本歌词，对普通文本按步进时间戳进行标准 LRC 格式化
    -- 关键保障：Lazer 宿主在 _parsePlainLrc 中严格校验 [mm:ss.xx]，无时间戳的行会被完全丢弃！
    -- 格式化为 stepped LRC 确保 Lazer 能够完整解析每一行并正常呈现滚动/纯文本歌词视图
    log("formatting_plain_lyrics_to_stepped", { len = string.len(tostring(res.plainLyrics)) })
    local plain_lines = {}
    for _, line in ipairs(split_text_lines(tostring(res.plainLyrics))) do
      local fb = 1
      local lb = string.len(line)
      while fb <= lb and string.byte(line, fb) <= 32 do fb = fb + 1 end
      while lb >= fb and string.byte(line, lb) <= 32 do lb = lb - 1 end
      if lb >= fb then
        table.insert(plain_lines, safe_sub(line, fb, lb))
      end
    end

    if #plain_lines > 0 then
      local total_sec = tonumber(duration_s) or 180
      local step_ms = math.max(2500, math.floor((total_sec * 1000) / #plain_lines))
      local cur_ms = 0
      local lrc_buf = {}
      for _, text in ipairs(plain_lines) do
        local m = math.floor(cur_ms / 60000)
        local s = math.floor((cur_ms % 60000) / 1000)
        local ms = math.floor((cur_ms % 1000) / 10)
        local stamp = string.format("[%02d:%02d.%02d]", m, s, ms)
        table.insert(lrc_buf, stamp .. text)
        table.insert(lines, {
          startMs = cur_ms,
          time = cur_ms,
          text = text
        })
        cur_ms = cur_ms + step_ms
      end
      raw_lrc = table.concat(lrc_buf, "\n")
      is_synced = true
    end
  end

  if not raw_lrc or string.len(raw_lrc) == 0 then
    log("no_raw_lrc_generated", {})
    return nil
  end

  log("final_lrc_ready", {
    is_synced = is_synced,
    lines_count = #lines,
    raw_lrc_len = string.len(raw_lrc)
  })

  return {
    lines = lines,
    raw_lrc = raw_lrc,
    source = "lrclib",
    synced = is_synced,
    hasSynced = is_synced
  }
end

return lyrics_service
