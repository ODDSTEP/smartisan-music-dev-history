--[[
  Spotube 核心置信度音源打分匹配器 (Confidence Scoring Matcher)
  对齐 team-spotube/spotube 官方 RealNewPipeAudioAPI.kt 算法逻辑
--]]

local matcher = {}

--- 纯字节分词提取
function matcher.words(str)
  local list = {}
  if not str then return list end
  local len = string.len(str)
  local start_i = nil
  for i = 1, len do
    local b = string.byte(str, i)
    if b > 32 then
      if not start_i then start_i = i end
    else
      if start_i then
        table.insert(list, string.sub(str, start_i, i - 1))
        start_i = nil
      end
    end
  end
  if start_i then
    table.insert(list, string.sub(str, start_i, len))
  end
  return list
end

--- 字符串清洗与归一化（去除标点与多余空白，全转小写，避开正则缺陷）
function matcher.normalize(str)
  if not str or type(str) ~= "string" then return "" end
  local s = string.lower(str)
  local len = string.len(s)
  local out = {}
  local in_paren = 0
  for i = 1, len do
    local b = string.byte(s, i)
    if b == 40 or b == 91 then -- '(' or '['
      in_paren = in_paren + 1
    elseif b == 41 or b == 93 then -- ')' or ']'
      if in_paren > 0 then in_paren = in_paren - 1 end
    elseif in_paren == 0 then
      -- 保留字母、数字与非 ASCII 字符 (如中日文字符 b > 127)
      -- 宿主 lua_dardo_plus 的 string.byte 可能返回 UTF-16 code unit (>255)，
      -- 不能用 string.char(b)，否则会抛 "value out of range"；统一用原字符切片。
      if (b >= 48 and b <= 57) or (b >= 97 and b <= 122) or b > 127 then
        table.insert(out, string.sub(s, i, i))
      else
        table.insert(out, " ")
      end
    end
  end
  local clean = table.concat(out)
  local words = matcher.words(clean)
  return table.concat(words, " ")
end

--- 核心词提纯
function matcher.core_title(title)
  return matcher.normalize(title)
end

--- 提取主歌手 (多歌手取第一位，纯子串切分)
function matcher.primary_artist(artist)
  local raw = tostring(artist or "")
  for _, sep in ipairs({",", ";", "&", "、", " feat", " ft", " / "}) do
    local p = string.find(raw, sep, 1, true)
    if p then raw = string.sub(raw, 1, p - 1) end
  end
  return matcher.normalize(raw)
end

--- 判断候选上传者/标题是否包含目标主歌手 (用于本地化标题兜底)
function matcher.artist_matches(track_artist, candidate_uploader, candidate_title)
  local primary = matcher.primary_artist(track_artist)
  if primary == "" then return false end
  local up = matcher.normalize(candidate_uploader or "")
  local ti = matcher.normalize(candidate_title or "")
  return string.find(up, primary, 1, true) ~= nil or string.find(ti, primary, 1, true) ~= nil
end

--- 计算音轨匹配置信度得分 (0.0 ~ 1.0)
-- @param track: Spotify 原曲信息 { title, artist, durationMs, album }
-- @param candidate: YouTube 候选曲目 { id, title, uploader, durationMs }
function matcher.score(track, candidate)
  local confidence = 0.0

  local cand_title = matcher.normalize(candidate.title or "")
  local cand_uploader = matcher.normalize(candidate.uploader or "")
  local raw_uploader = candidate.uploader or ""

  local target_title = matcher.core_title(track.title or "")
  local target_artist = matcher.normalize(track.artist or "")
  local target_duration = tonumber(track.durationMs) or 0
  local cand_duration = tonumber(candidate.durationMs) or 0

  -- 主歌手 (多歌手取第一位) 用于硬熔断与上传者匹配
  local primary_artist = matcher.primary_artist(track.artist)
  local artist_key = (string.len(primary_artist) > 0) and primary_artist or target_artist

  -- 0. 艺人硬熔断：目标歌手存在时，上传者与标题都不含该歌手 → 直接 0 分 (杜绝同名他歌)
  if string.len(artist_key) > 0 then
    local artist_in_uploader = string.find(cand_uploader, artist_key, 1, true) ~= nil
    local artist_in_title = string.find(cand_title, artist_key, 1, true) ~= nil
    if not artist_in_uploader and not artist_in_title then
      return 0.0
    end
  end

  -- 0. 时长硬熔断判定 (Hard Veto): 若时长相差悬殊，直接一票否决 (0.0 分)，杜绝同艺人误匹配
  if target_duration >= 45000 and cand_duration > 0 then
    local diff_ms = math.abs(cand_duration - target_duration)
    if diff_ms > 35000 and (diff_ms / target_duration) > 0.18 then
      return 0.0
    end
  end

  -- 1. 标题匹配度 (+0.4)
  local is_title_matched = false
  if string.len(target_title) > 0 and string.find(cand_title, target_title, 1, true) then
    confidence = confidence + 0.4
    is_title_matched = true
  else
    -- 分词匹配
    local words = matcher.words(target_title)
    local total_words = #words
    local matched_words = 0
    for _, word in ipairs(words) do
      if string.find(cand_title, word, 1, true) then
        matched_words = matched_words + 1
      end
    end
    if total_words > 0 and (matched_words / total_words) >= 0.75 then
      confidence = confidence + 0.35
      is_title_matched = true
    elseif total_words > 0 and (matched_words / total_words) >= 0.5 then
      confidence = confidence + 0.2
      is_title_matched = true
    end
  end

  -- 若标题核心词完全未命中 (0 重合)，直接熔断 0 分，防止同艺人其他热门歌曲冒充
  if not is_title_matched and string.len(target_title) > 0 then
    return 0.0
  end

  -- 2. 上传者/艺人匹配度 (+0.3)
  local is_uploader_match = false
  if string.len(artist_key) > 0 and string.len(cand_uploader) > 0 then
    if string.find(cand_uploader, artist_key, 1, true) or string.find(artist_key, cand_uploader, 1, true) then
      confidence = confidence + 0.3
      is_uploader_match = true
    end
  end

  -- 3. 时长精细匹配 (+0.1 ~ +0.2)
  if target_duration > 0 and cand_duration > 0 then
    local diff_ms = math.abs(cand_duration - target_duration)
    if diff_ms <= 8000 then
      -- 误差 <= 8 秒，极高概率为官方录音室原版
      confidence = confidence + 0.2
    elseif diff_ms <= 20000 then
      -- 误差 <= 20 秒
      confidence = confidence + 0.1
    end
  end

  -- 4. 艺人名出现在视频标题中 (+0.1)
  if string.len(artist_key) > 0 and string.find(cand_title, artist_key, 1, true) then
    confidence = confidence + 0.1
  end

  -- 5. 官方 Topic 频道判定 (+0.1 优先选择)
  -- YouTube 官方生成的 "Artist - Topic" 频道为直接发行的纯音频流，音质最佳且无 MV 杂音
  local is_topic_channel = string.find(string.lower(raw_uploader), "topic", 1, true) ~= nil
  if is_topic_channel and is_uploader_match then
    confidence = confidence + 0.1
  end

  if confidence > 1.0 then
    confidence = 1.0
  end

  return confidence
end

--- 从一组候选视频中选出最佳匹配者
function matcher.find_best_match(track, candidates)
  if not candidates or #candidates == 0 then
    return nil, 0
  end

  local best_cand = nil
  local max_score = -1

  for _, cand in ipairs(candidates) do
    local s = matcher.score(track, cand)
    if s > max_score then
      max_score = s
      best_cand = cand
    end
  end

  -- 严格置信度门槛保护 (>= 0.45)：杜绝盲目兜底无关歌曲
  if max_score >= 0.45 then
    return best_cand, max_score
  end

  -- 未能达到置信度门槛，返回 nil 触发备用通道或兜底
  return nil, max_score
end

return matcher
