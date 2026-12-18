const civicLensService = require('../services/civicLensService');
const { sendSuccess, AppError } = require('../utils/response');
const { isCitizen } = require('../utils/roles');

const analyzeArea = async (req, res, next) => {
  try {
    const { geometry, date_from: dateFrom = null, date_to: dateTo = null } = req.body || {};
    for (const date of [dateFrom, dateTo]) {
      if (date && !/^\d{4}-\d{2}-\d{2}$/.test(date)) throw new AppError('Dates must use YYYY-MM-DD.', 400, 'INVALID_DATE');
    }
    if (dateFrom && dateTo && dateFrom > dateTo) throw new AppError('Start date must be before end date.', 400, 'INVALID_DATE_RANGE');
    const report = await civicLensService.analyzeArea({ geometry, dateFrom, dateTo, requester: req.user || null });
    return sendSuccess(res, report, 'CivicLens area report generated from CivicFix records.');
  } catch (err) { return next(err); }
};

const submitSatisfaction = async (req,res,next) => {
  try {
    if (!req.user || !isCitizen(req.user)) throw new AppError('Only citizen accounts can submit locality satisfaction.',403,'FORBIDDEN');
    const result=await civicLensService.submitAreaSatisfaction({userId:req.user.id,...req.body});
    return sendSuccess(res,result,'Locality satisfaction response recorded. This represents participating CivicFix users.',201);
  } catch(err){return next(err);}
};

module.exports = { analyzeArea, submitSatisfaction };
