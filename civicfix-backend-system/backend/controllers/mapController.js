const mapService = require('../services/mapService');
const { sendSuccess } = require('../utils/response');

const getMapIssues = async (req, res, next) => {
  try {
    const pins = await mapService.getMapIssues(req.query);
    return sendSuccess(res, pins, 'Map issues retrieved successfully.', 200, {
      count: pins.length,
    });
  } catch (err) {
    return next(err);
  }
};

const getHeatmap = async (req, res, next) => {
  try {
    const heatmap = await mapService.getHeatmapData(req.query);
    return sendSuccess(res, heatmap, 'Civic heatmap statistics retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  getMapIssues,
  getHeatmap,
};
