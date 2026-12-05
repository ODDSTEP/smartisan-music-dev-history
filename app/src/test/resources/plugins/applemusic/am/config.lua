-- Fixed wire constants for amp-api.music.apple.com.
--
-- Everything here was recovered from the Android Music 7.0.3 build (1626) and
-- then confirmed against the live service. Nothing in this file is a secret:
-- the developer token is a short-lived public web token the player page ships
-- to every visitor, so it is fetched at runtime rather than baked in.
local M = {}

-- Media API origin. The Android build hardcodes the same host
-- (`w9/k.smali`, `"https://amp-api.music.apple.com/"`).
M.api = "https://amp-api.music.apple.com"

-- The public web player. Its HTML names the JS bundle that carries the
-- developer token, and its origin is what amp-api expects on `Origin`.
M.web = "https://music.apple.com"

-- Storefront the catalogue is read from. Overridden by the `storefront`
-- setting; the account's own storefront wins once a user token is present.
M.default_storefront = "us"

-- Language tag for localized catalogue strings.
M.default_language = "en-US"

-- The desktop player UA. The service answers the same for any modern UA, but
-- matching the web player keeps the catalogue shapes identical to what was
-- measured during reverse engineering.
M.user_agent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
  .. "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

-- `kid` of the developer token the web player embeds. The bundle ships three
-- JWTs; only this one is accepted by amp-api (`iss` is `AMPWebPlay`).
M.developer_token_kid = "WebPlayKid"

-- Artwork hosts. `is1-ssl.mzstatic.com`-style URLs come back with a
-- `{w}x{h}bb.jpg` template the host fills in.
M.artwork_hosts = { "*.mzstatic.com" }
M.artwork_resize_parameter = "{w}x{h}bb.jpg"

-- Preview clips are the only DRM-free audio the service hands out. They are
-- 90 seconds of the track, encoded as AAC in an unprotected MP4 container.
M.preview_mime = "audio/mp4"
M.preview_suffix = "m4a"
M.preview_seconds = 90

-- Page size the web player uses for catalogue shelves.
M.page_default = 25
M.page_max = 100

-- Cookies that matter when a listener pastes a browser session. The music
-- user token is the one amp-api checks; `dsid` identifies the account.
M.cookie_user_token = "media-user-token"
M.cookie_dsid = "dsid"

return M
