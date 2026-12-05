-- Session state that outlives one operation.
--
-- The pasted cookie is the only thing written to plugin storage. The verified
-- account is rebuilt at most once per VM start, which keeps storage writes off
-- the hot path.
local M = {}

local COOKIE_KEY = "session_cookie"
local cookie = host.storage_get(COOKIE_KEY)
if type(cookie) ~= "string" then cookie = "" end

M.user = nil

local function token_of(value)
  if type(value) ~= "string" or value == "" then return "" end
  local token = host.cookie_field(value, "media-user-token")
  if token == nil then return "" end
  return token
end

function M.cookie()
  return cookie
end

function M.cookie_field(name)
  if cookie == "" then return nil end
  local value = host.cookie_field(cookie, name)
  if value == nil or value == "" then return nil end
  return value
end

function M.user_token()
  return token_of(cookie)
end

function M.set_cookie(value)
  local next_value = value
  if type(next_value) ~= "string" then next_value = "" end
  if next_value == cookie then return end
  cookie = next_value
  if next_value == "" then
    host.storage_set(COOKIE_KEY, nil)
  else
    host.storage_set(COOKIE_KEY, next_value)
  end
end

function M.set_user(value)
  M.user = value
end

return M
