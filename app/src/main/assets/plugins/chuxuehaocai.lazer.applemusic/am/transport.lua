-- HTTP surface for amp-api.music.apple.com.
--
-- Two credentials gate the service and they are completely different things:
--
--   developer token  a short lived JWT the public web player ships inside its
--                    JS bundle. Recovered here by fetching the player page,
--                    naming the bundle it loads, and picking the JWT whose
--                    `kid` is `WebPlayKid`. Anonymous catalogue reads need
--                    nothing else.
--
--   music user token the listener's own session, spelled `media-user-token`
--                    (all lower case) as a header. amp-api only accepts it on
--                    `/v1/me/*` and on playback. It comes from an apple.com
--                    cookie the listener pastes in.
--
-- Only this module builds request headers, so no caller can accidentally leak
-- or mis-scope a credential.
local config = require("am.config")

local M = {}

-- Token cache. The developer token lives for months, so it is persisted; the
-- user token is read from the stored cookie on every request instead of being
-- copied into a second place.
local token_key = "developer_token"
local token_value = host.storage_get(token_key)
if type(token_value) ~= "string" then token_value = "" end
local token_fetched_at = 0
local storefront_cache = nil
local language_cache = nil

function M.set_language(value)
  language_cache = value
end

function M.language()
  if language_cache ~= nil then return language_cache end
  return config.default_language
end

-- Reads `label` straight out of a JWT payload without verifying it: the
-- signature is the service's business, we only need to know which token this
-- is and roughly when it expires.
local function jwt_payload(token)
  local first = nil
  local at = 1
  while true do
    local found = string.find(token, ".", at, true)
    if found == nil then break end
    first = found
    at = found + 1
  end
  if first == nil then return nil end
  local second = nil
  at = first + 1
  while true do
    local found = string.find(token, ".", at, true)
    if found == nil then break end
    second = found
    at = found + 1
  end
  if second == nil then second = string.len(token) + 1 end
  local segment = string.sub(token, first + 1, second - 1)
  -- base64url -> base64, then pad
  local buffer = {}
  for index = 1, string.len(segment) do
    local char = string.sub(segment, index, index)
    if char == "-" then char = "+" elseif char == "_" then char = "/" end
    buffer[#buffer + 1] = char
  end
  local encoded = table.concat(buffer)
  local remainder = string.len(encoded) % 4
  if remainder == 2 then encoded = encoded .. "=="
  elseif remainder == 3 then encoded = encoded .. "=" end
  local ok, decoded = pcall(host.crypto, { operation = "base64_decode", text = encoded })
  if not ok or type(decoded) ~= "string" then return nil end
  local parsed_ok, parsed = pcall(host.json_decode, decoded)
  if not parsed_ok or type(parsed) ~= "table" then return nil end
  return parsed
end

local function jwt_header(token)
  local dot = string.find(token, ".", 1, true)
  if dot == nil then return nil end
  local segment = string.sub(token, 1, dot - 1)
  local buffer = {}
  for index = 1, string.len(segment) do
    local char = string.sub(segment, index, index)
    if char == "-" then char = "+" elseif char == "_" then char = "/" end
    buffer[#buffer + 1] = char
  end
  local encoded = table.concat(buffer)
  local remainder = string.len(encoded) % 4
  if remainder == 2 then encoded = encoded .. "=="
  elseif remainder == 3 then encoded = encoded .. "=" end
  local ok, decoded = pcall(host.crypto, { operation = "base64_decode", text = encoded })
  if not ok or type(decoded) ~= "string" then return nil end
  local parsed_ok, parsed = pcall(host.json_decode, decoded)
  if not parsed_ok or type(parsed) ~= "table" then return nil end
  return parsed
end

-- Everything in this section is built out of `string.find` with plain search
-- rather than character loops. Each plugin call runs under a fixed VM
-- instruction budget (250000), and a per-character walk over a multi-megabyte
-- document spends it before the request is even built - the host reports that
-- as a timeout, not as a slow plugin.

-- Reads up to `count` delimited fields out of a document: locate `prefix`,
-- then the terminating `delimiter`. Returns the list of slices between them.
local function delimited_runs(text, prefix, delimiter, count)
  local out = {}
  local at = 1
  local limit = count or 8
  while #out < limit do
    local open = string.find(text, prefix, at, true)
    if open == nil then break end
    local start = open + string.len(prefix)
    local stop = string.find(text, delimiter, start, true)
    if stop == nil then break end
    local value = string.sub(text, start, stop - 1)
    if value ~= "" then out[#out + 1] = value end
    at = stop + 1
  end
  return out
end

-- Finds the bundle the player page loads. The tag is
-- `<script type="module" crossorigin src="/assets/index~XXXXXXXX.js">`, so the
-- path is the quoted run after `src="`.
local function find_bundle_path(html)
  local out = {}
  local at = 1
  while #out < 8 do
    local marker = string.find(html, "/assets/index~", at, true)
    if marker == nil then break end
    local stop = string.find(html, "\"", marker, true)
    if stop == nil then break end
    local candidate = string.sub(html, marker, stop - 1)
    local tail = string.sub(candidate, string.len(candidate) - 2)
    if tail == ".js" then out[#out + 1] = candidate end
    at = stop + 1
  end
  if #out > 0 then return out end
  -- Fall back to any quoted asset script if the naming scheme changes.
  at = 1
  while #out < 8 do
    local marker = string.find(html, "/assets/", at, true)
    if marker == nil then break end
    local stop = string.find(html, "\"", marker, true)
    if stop == nil then break end
    local candidate = string.sub(html, marker, stop - 1)
    if string.len(candidate) > 12 then
      local tail = string.sub(candidate, string.len(candidate) - 2)
      if tail == ".js" then out[#out + 1] = candidate end
    end
    at = stop + 1
  end
  return out
end

-- True when `token` has exactly two dots, i.e. three segments.
local function has_three_segments(token)
  local first = string.find(token, ".", 1, true)
  if first == nil then return false end
  local second = string.find(token, ".", first + 1, true)
  if second == nil then return false end
  local third = string.find(token, ".", second + 1, true)
  if third ~= nil then return false end
  return true
end

-- Collects the JWTs a bundle carries.
--
-- They are quoted literals (`"eyJ...`). Anchoring on the quote is what keeps
-- the payload segment of a token from being mistaken for another token: the
-- payload is itself base64url starting with `eyJ` (it encodes `{"`), but it is
-- not preceded by a quote.
local function scan_tokens(text)
  local out = {}
  local at = 1
  while #out < 8 do
    local open = string.find(text, "\"eyJ", at, true)
    if open == nil then break end
    local start = open + 1
    local stop = string.find(text, "\"", start, true)
    if stop == nil then break end
    local token = string.sub(text, start, stop - 1)
    if string.len(token) > 80 and has_three_segments(token) then
      out[#out + 1] = token
    end
    at = stop + 1
  end
  return out
end

-- The player page answers 302 to `/{storefront}` for a visitor whose IP maps
-- to another storefront (a China egress lands on `/cn`), and `host.http` does
-- not follow redirects. `Location` also arrives with the CRLF the server sent,
-- so it must be trimmed before it is compared or joined.
local function header_of(response, name)
  local headers = type(response.headers) == "table" and response.headers or {}
  local value = headers[name]
  if value == nil then
    value = headers[string.lower(name)]
  end
  if value == nil then
    value = headers[string.upper(name)]
  end
  if type(value) ~= "string" then return nil end
  local text = value
  local first = 1
  local last = string.len(text)
  while first <= last and string.byte(text, first) <= 32 do first = first + 1 end
  while last >= first and string.byte(text, last) <= 32 do last = last - 1 end
  if last < first then return nil end
  return string.sub(text, first, last)
end

local function get_following_redirect(url, accept)
  local target = url
  for _ = 1, 4 do
    local response = host.http({
      url = target,
      method = "GET",
      headers = {
        ["User-Agent"] = config.user_agent,
        ["Accept"] = accept or "text/html",
        ["Accept-Language"] = "en-US,en;q=0.9",
      },
    })
    if type(response) ~= "table" then return nil end
    local status = tonumber(response.status)
    if status == nil then return nil end
    if status >= 300 and status < 400 then
      local location = header_of(response, "location")
      if location == nil or location == "" then return nil end
      if string.sub(location, 1, 1) == "/" then
        target = config.web .. location
      elseif string.sub(location, 1, 8) == "https://" then
        target = location
      elseif string.sub(location, 1, 7) == "http://" then
        target = "https://" .. string.sub(location, 8)
      else
        return nil
      end
    else
      return response
    end
  end
  return nil
end

local function fetch_developer_token()
  local response = get_following_redirect(config.web .. "/us/browse", "text/html")
  if type(response) ~= "table" or tonumber(response.status) ~= 200 then
    error("Gateway code 40", 0)
  end
  local bundles = find_bundle_path(response.body or "")
  -- Newest bundles are listed first; the token lives in any of them, so walk
  -- the list until a `WebPlayKid` token shows up.
  for index = 1, #bundles do
    if index > 6 then break end
    local script = host.http({
      url = config.web .. bundles[index],
      method = "GET",
      headers = { ["User-Agent"] = config.user_agent, ["Accept"] = "*/*" },
    })
    if type(script) == "table" and tonumber(script.status) == 200 then
      local tokens = scan_tokens(script.body or "")
      for token_index = 1, #tokens do
        local header = jwt_header(tokens[token_index])
        if type(header) == "table" then
          local kid = header.kid
          if type(kid) == "string" and string.find(kid, config.developer_token_kid, 1, true) ~= nil then
            return tokens[token_index]
          end
        end
      end
    end
  end
  error("Gateway code 40", 0)
end

-- Returns a usable developer token, refreshing only when the cached one is
-- missing or already expired.
function M.developer_token()
  if token_value ~= "" then
    local payload = jwt_payload(token_value)
    local expires = type(payload) == "table" and tonumber(payload.exp) or nil
    if expires == nil or expires * 1000 > host.now() + 3600000 then
      return token_value
    end
  end
  local fresh = fetch_developer_token()
  token_value = fresh
  token_fetched_at = host.now()
  pcall(host.storage_set, token_key, fresh)
  return fresh
end

function M.forget_developer_token()
  token_value = ""
  token_fetched_at = 0
  pcall(host.storage_set, token_key, nil)
end

-- The listener's own credentials. `session` is a compact Cookie header; the
-- user token is one of its fields.
local user_token = ""

function M.set_user_token(value)
  if type(value) ~= "string" then value = "" end
  user_token = value
end

function M.user_token()
  return user_token
end

function M.signed_in()
  return user_token ~= ""
end

function M.set_storefront(value)
  if type(value) == "string" and string.len(value) == 2 then
    storefront_cache = string.lower(value)
  end
end

function M.storefront()
  if storefront_cache ~= nil then return storefront_cache end
  return config.default_storefront
end

-- ---------------------------------------------------------------------------
-- Request envelope
-- ---------------------------------------------------------------------------

local function query_string(values)
  if type(values) ~= "table" then return "" end
  local keys = {}
  for key in pairs(values) do keys[#keys + 1] = key end
  table.sort(keys)
  local parts = {}
  for index = 1, #keys do
    local key = keys[index]
    local value = values[key]
    if value ~= nil then
      parts[#parts + 1] = host.url_encode(key) .. "=" .. host.url_encode(tostring(value))
    end
  end
  if #parts == 0 then return "" end
  return "?" .. table.concat(parts, "&")
end

-- Classifies a failed answer.
--
-- Two different credentials can fail and they must not be treated alike:
--   `code 40300` / a bare 401  the developer token was rejected; worth one
--                              refresh and retry
--   `code 40301`               the *listener's* music user token was rejected;
--                              refreshing the developer token cannot help, so
--                              the caller must drop the stale session instead
-- 401 bodies are empty (no JSON), which is why the status is checked first.
local function credential_failure(status, body)
  if status == 401 then return "developer" end
  local ok, decoded = pcall(host.json_decode, body or "")
  if ok and type(decoded) == "table" then
    local errors = decoded.errors
    local first = type(errors) == "table" and errors[1] or nil
    if type(first) == "table" then
      local code = tonumber(first.code)
      if code == 40301 then return "user" end
      if code == 40300 or code == 40100 then return "developer" end
    end
  end
  if status == 403 then return "user" end
  return nil
end

local function json_error(status, body)
  -- amp-api answers `{"errors":[{"status":"403","code":"40301",...}]}`. Only
  -- the status and the code leave the plugin: the body can quote a mistake in
  -- the credential and must never reach the host.
  local code = nil
  local ok, decoded = pcall(host.json_decode, body or "")
  if ok and type(decoded) == "table" then
    local errors = decoded.errors
    local first = type(errors) == "table" and errors[1] or nil
    if type(first) == "table" then
      code = tonumber(first.code) or tonumber(first.status)
    end
  end
  local kind = credential_failure(status, body)
  if kind ~= nil then error("Gateway code 40", 0) end
  if status == 404 then error("Gateway code 70", 0) end
  if status == 429 then error("HTTP 429", 0) end
  local named = tonumber(code)
  if named ~= nil then error("Gateway code " .. tostring(math.floor(named)), 0) end
  error("HTTP " .. tostring(status), 0)
end

-- Sends one request and returns the decoded JSON object (or the raw string
-- body when `options.raw` is set).
function M.request(spec)
  local options = spec or {}
  local path = options.path or ""
  local method = options.method or "GET"
  local auth = options.auth ~= false

  local headers = {
    ["User-Agent"] = config.user_agent,
    ["Accept"] = "application/json",
    ["Accept-Language"] = M.language() .. ",en;q=0.9",
    ["Origin"] = config.web,
    ["Referer"] = config.web .. "/",
  }
  if options.headers ~= nil then
    for key, value in pairs(options.headers) do headers[key] = value end
  end
  if auth then
    headers["Authorization"] = "Bearer " .. M.developer_token()
    if options.user and user_token ~= "" then
      headers["media-user-token"] = user_token
    end
  end

  local query = options.query
  if query == nil then query = {} end
  if query.platform == nil then query.platform = "web" end
  if query.l == nil then query.l = M.language() end
  local url = config.api .. path .. query_string(query)

  local envelope = { url = url, method = method, headers = headers }
  if options.body ~= nil then
    headers["Content-Type"] = "application/json"
    if type(options.body) == "table" then
      envelope.body = host.json_encode(options.body)
    else
      envelope.body = tostring(options.body)
    end
  end

  local response = host.http(envelope)
  if type(response) ~= "table" then error("HTTP 0", 0) end
  local status = tonumber(response.status)
  if status == nil then error("HTTP 0", 0) end
  status = math.floor(status)
  local body = response.body or ""
  if status < 200 or status >= 300 then
    -- Only a rejected *developer* token is worth a retry: it rotates and a
    -- cached copy can outlive it. A rejected user token would fail the retry
    -- identically, so it goes straight to the caller as `Gateway code 40` and
    -- the session layer drops the stale cookie.
    if auth and not options.retried and credential_failure(status, body) == "developer" then
      M.forget_developer_token()
      local retried = {}
      for key, value in pairs(options) do retried[key] = value end
      retried.retried = true
      return M.request(retried)
    end
    json_error(status, body)
  end
  if options.raw then return body end
  if body == "" then return {} end
  local ok, decoded = pcall(host.json_decode, body)
  if not ok or type(decoded) ~= "table" then error("INVALID_JSON", 0) end
  return decoded
end

-- Catalogue helper: `/{kind}/{id}` under the active storefront.
function M.catalog(path, query, resource)
  local storefront = M.storefront()
  local target = "/v1/catalog/" .. storefront .. path
  return M.request({ path = target, query = query, user = resource == true })
end

function M.library(path, query)
  return M.request({ path = "/v1/me" .. path, query = query, user = true })
end

-- Exposed so a contract test can pin the credential classification without
-- reaching the network: getting this wrong turns a stale user token into an
-- endless developer-token refresh.
M.credential_failure = credential_failure

return M
