const rateLimit = require('express-rate-limit');

const buildLimitHandler = (code, message) => (req, res) =>
  res.status(429).json({
    success: false,
    message,
    error: {
      code,
    },
  });

const keyByUserOrIp = (req) => {
  if (req.user && req.user.id) {
    return `user:${req.user.id}`;
  }
  const authHeader = req.headers && req.headers.authorization;
  if (authHeader && authHeader.startsWith('Bearer ')) {
    const tokenTail = authHeader.slice(-16).trim();
    if (tokenTail) return `bearer:${tokenTail}:${req.ip || 'unknown'}`;
  }
  return req.ip || 'unknown';
};

// General API rate limiter (keyed by authenticated session / user to prevent shared-IP throttling)
const apiLimiter = rateLimit({
  windowMs: 15 * 60 * 1000,
  max: 600,
  keyGenerator: keyByUserOrIp,
  skip: (req) => req.method === 'GET' && /\/image\/?$/i.test(req.path),
  standardHeaders: true,
  legacyHeaders: false,
  handler: buildLimitHandler(
    'RATE_LIMIT_EXCEEDED',
    'Too many requests. Please try again after a few minutes.'
  ),
});

// Strict authentication rate limiter to mitigate brute-force attempts
const authLimiter = rateLimit({
  windowMs: 15 * 60 * 1000,
  max: 25,
  standardHeaders: true,
  legacyHeaders: false,
  handler: buildLimitHandler(
    'AUTH_RATE_LIMIT_EXCEEDED',
    'Too many authentication attempts. Please wait 15 minutes and try again.'
  ),
});

// Dedicated rate limiter for Gemini AI vision analysis endpoints
const aiLimiter = rateLimit({
  windowMs: 15 * 60 * 1000,
  max: 20,
  keyGenerator: keyByUserOrIp,
  standardHeaders: true,
  legacyHeaders: false,
  handler: buildLimitHandler(
    'AI_RATE_LIMIT_EXCEEDED',
    'AI image analysis rate limit reached. You can still submit your complaint manually.'
  ),
});

// Write limiter for public comments, moderation reports, and image uploads
const writeLimiter = rateLimit({
  windowMs: 15 * 60 * 1000,
  max: 60,
  keyGenerator: keyByUserOrIp,
  standardHeaders: true,
  legacyHeaders: false,
  handler: buildLimitHandler(
    'WRITE_RATE_LIMIT_EXCEEDED',
    'Too many submissions in a short period. Please slow down and try again.'
  ),
});

module.exports = {
  apiLimiter,
  authLimiter,
  aiLimiter,
  writeLimiter,
};
