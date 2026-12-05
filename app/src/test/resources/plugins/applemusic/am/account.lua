-- Sign-in, session and account identity.
--
-- Apple exposes no QR or password flow that a third party may drive, so the
-- only honest sign-in is the listener pasting the cookies their browser
-- already holds. Two fields matter:
--
--   media-user-token  the session amp-api checks on `/v1/me/*` and playback
--   dsid              the numeric account id, used for the header the app
--                     sends alongside it
--
-- Anonymous reading stays fully available; a session only unlocks the
-- listener's library, favourites and lyrics.
local models = require("am.models")
local store = require("am.store")
local transport = require("am.transport")

local M = {}

local function split_lines(value)
  local out = {}
  local start = 1
  local length = string.len(value)
  for index = 1, length do
    local byte = string.byte(value, index)
    if byte == 10 or byte == 13 then
      local line = string.sub(value, start, index - 1)
      if line ~= "" then out[#out + 1] = line end
      start = index + 1
    end
  end
  if start <= length then
    local line = string.sub(value, start)
    if line ~= "" then out[#out + 1] = line end
  end
  return out
end

local function strip_header_name(line)
  local trimmed = models.trim(line)
  if string.lower(string.sub(trimmed, 1, 11)) == "set-cookie:" then
    return string.sub(trimmed, 12)
  end
  if string.lower(string.sub(trimmed, 1, 7)) == "cookie:" then
    return string.sub(trimmed, 8)
  end
  return trimmed
end

-- Normalizes whatever the listener pasted into one compact Cookie header.
-- Browser "Copy as cURL" and devtools both produce multi-line text, so the
-- lines are flattened before the host compacts them.
local function cookie_header(value)
  local raw = models.text(value)
  if raw == "" then return "" end
  local lines = split_lines(raw)
  for index = 1, #lines do lines[index] = strip_header_name(lines[index]) end
  local compact = host.cookie_compact(table.concat(lines, "; "))
  if compact == nil then return "" end
  return compact
end

-- Profile shape amp-api answers on `/v1/me`. Only the display fields are read.
local function profile_of(body)
  if type(body) ~= "table" then return nil end
  local data = type(body.data) == "table" and body.data or {}
  local rows = models.list(data.data)
  local row = rows[1]
  if type(row) ~= "table" then
    row = type(data.attributes) == "table" and data or nil
  end
  if type(row) ~= "table" then return nil end
  local attributes = type(row.attributes) == "table" and row.attributes or row
  local id = models.text(row.id)
  if id == "" then id = models.text(attributes.id) end
  local name = models.text(attributes.name)
  if name == "" then name = models.text(attributes.handle) end
  if name == "" then name = "Apple Music" end
  local user = { id = id, name = name }
  local avatar = models.cover(attributes.artwork, 160)
  if avatar ~= nil then user.avatarUrl = avatar end
  return user
end

-- Reads the account behind the stored cookie. Returns nil when the token is
-- absent or the service rejects it, so a stale paste never keeps the platform
-- looking signed in.
function M.session()
  local token = store.user_token()
  if token == "" then
    store.set_user(nil)
    return nil
  end
  transport.set_user_token(token)
  local ok, body = pcall(transport.request, {
    path = "/v1/me/account",
    query = {},
    user = true,
  })
  if not ok then
    local reason = tostring(body)
    -- 40 is the plugin's own "credential rejected" code.
    if string.find(reason, "Gateway code 40", 1, true) ~= nil then
      store.set_user(nil)
      return nil
    end
    if string.find(reason, "Gateway code 70", 1, true) ~= nil then
      store.set_user(nil)
      return nil
    end
    error(body, 0)
  end
  local user = profile_of(body)
  if user == nil then
    -- `/v1/me/account` can answer an empty document for a valid token; fall
    -- back to the storefront call, which is the cheapest identity probe.
    local probe_ok, probe = pcall(transport.request, { path = "/v1/me/storefront", query = {}, user = true })
    if probe_ok then
      local storefront = nil
      if type(probe.data) == "table" then
        local first = models.list(probe.data)[1]
        if type(first) == "table" then storefront = models.text(first.id) end
      end
      if storefront ~= nil and #storefront == 2 then
        transport.set_storefront(storefront)
      end
      user = { id = models.text(store.cookie_field("dsid")), name = "Apple Music" }
    end
  end
  store.set_user(user)
  return user
end

-- Reads the storefront the account belongs to. This is what makes a Japanese
-- or Chinese catalogue appear without the listener picking it by hand.
function M.storefront()
  local ok, body = pcall(transport.request, { path = "/v1/me/storefront", query = {}, user = true })
  if not ok then return nil end
  local data = type(body.data) == "table" and body.data or {}
  local first = models.list(data.data)[1]
  if type(first) == "table" then
    local id = models.text(first.id)
    if #id == 2 then
      transport.set_storefront(id)
      return string.lower(id)
    end
  end
  return nil
end

function M.login_cookie(value)
  local compact = cookie_header(value)
  if compact == "" then return M.session() end
  local token = host.cookie_field(compact, "media-user-token")
  if token == nil or token == "" then
    -- A cookie paste without the media user token cannot authorise anything;
    -- keep the previous valid session instead of wiping it.
    error("Gateway code 40", 0)
  end
  local previous = store.cookie()
  store.set_cookie(compact)
  transport.set_user_token(token)
  local ok, user = pcall(M.session)
  if not ok or user == nil then
    store.set_cookie(previous)
    transport.set_user_token(store.user_token())
    error("Gateway code 40", 0)
  end
  pcall(M.storefront)
  return user
end

function M.logout()
  store.set_cookie("")
  store.set_user(nil)
  transport.set_user_token("")
  return true
end

return M
