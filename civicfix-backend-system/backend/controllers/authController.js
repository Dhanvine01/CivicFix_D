const authService = require('../services/authService');
const { sendSuccess, sendCreated } = require('../utils/response');

const register = async (req, res, next) => {
  try {
    const { name, email, password, phone } = req.body;
    const result = await authService.registerCitizen({ name, email, password, phone });
    return sendCreated(res, result, 'Citizen account registered successfully.');
  } catch (err) {
    return next(err);
  }
};

const login = async (req, res, next) => {
  try {
    const { email, password } = req.body;
    const result = await authService.loginUser({ email, password });
    return sendSuccess(res, result, 'Login successful.');
  } catch (err) {
    return next(err);
  }
};

const getProfile = async (req, res, next) => {
  try {
    const profile = await authService.getUserProfile(req.user.id);
    return sendSuccess(res, profile, 'User profile retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const updateProfile = async (req, res, next) => {
  try {
    const { name, phone, current_password, new_password } = req.body;
    const updatedProfile = await authService.updateUserProfile(req.user.id, {
      name,
      phone,
      current_password,
      new_password,
    });
    return sendSuccess(res, updatedProfile, 'User profile updated successfully.');
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  register,
  login,
  getProfile,
  updateProfile,
};
