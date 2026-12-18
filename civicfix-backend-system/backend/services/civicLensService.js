const { query } = require('../config/db');
const { AppError } = require('../utils/response');
const { isDepartmentAdmin } = require('../utils/roles');

const pointInRing = (lng, lat, ring) => {
  let inside = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const [xi, yi] = ring[i];
    const [xj, yj] = ring[j];
    const cross = (lng - xi) * (yj - yi) - (lat - yi) * (xj - xi);
    if (Math.abs(cross) < 1e-10 && lng >= Math.min(xi, xj) && lng <= Math.max(xi, xj) && lat >= Math.min(yi, yj) && lat <= Math.max(yi, yj)) return true;
    if ((yi > lat) !== (yj > lat) && lng < ((xj - xi) * (lat - yi)) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
};

const validatePolygon = (geometry) => {
  if (!geometry || geometry.type !== 'Polygon' || !Array.isArray(geometry.coordinates) || geometry.coordinates.length !== 1) {
    throw new AppError('Provide a GeoJSON Polygon with one exterior ring.', 400, 'INVALID_AREA');
  }
  const ring = geometry.coordinates[0];
  if (!Array.isArray(ring) || ring.length < 4 || ring.length > 201) throw new AppError('Area boundary must contain 3 to 199 vertices.', 400, 'INVALID_AREA');
  const normalized = ring.map((p) => {
    if (!Array.isArray(p) || p.length < 2) throw new AppError('Invalid polygon coordinate.', 400, 'INVALID_AREA');
    const lng = Number(p[0]); const lat = Number(p[1]);
    if (!Number.isFinite(lat) || !Number.isFinite(lng) || lat < -90 || lat > 90 || lng < -180 || lng > 180) throw new AppError('Polygon coordinates are outside valid longitude/latitude bounds.', 400, 'INVALID_AREA');
    return [lng, lat];
  });
  const first = normalized[0]; const last = normalized[normalized.length - 1];
  if (first[0] !== last[0] || first[1] !== last[1]) throw new AppError('Polygon ring must be closed.', 400, 'INVALID_AREA');
  const area = Math.abs(normalized.slice(0, -1).reduce((s, p, i, a) => s + p[0] * a[(i + 1) % a.length][1] - a[(i + 1) % a.length][0] * p[1], 0) / 2);
  if (area < 1e-8 || area > 30) throw new AppError('Selected area is too small or too large to analyse.', 400, 'INVALID_AREA');
  return normalized;
};

const analyzeArea = async ({ geometry, dateFrom, dateTo, requester }) => {
  const ring = validatePolygon(geometry);
  const start = dateFrom ? new Date(`${dateFrom}T00:00:00.000Z`) : null;
  const end = dateTo ? new Date(`${dateTo}T00:00:00.000Z`) : null;
  if (end) end.setUTCDate(end.getUTCDate()+1);
  const compare = Boolean(start && end && end > start);
  const previousStart = compare ? new Date(start.getTime() - (end.getTime()-start.getTime())) : null;
  const values = [previousStart ? previousStart.toISOString() : (dateFrom || null), dateTo || null, isDepartmentAdmin(requester) ? requester.department_id : null];
  const { rows } = await query(`SELECT i.id, i.complaint_reference, i.status, i.submitted_at, i.resolved_at, i.closed_at,
      i.resolution_due_at, i.sla_breached_at, i.sla_status, i.reopen_count, i.latitude, i.longitude,
      i.department_id, d.name AS department_name, i.locality, i.category_id, c.category_name,
      f.resolution_rating, f.service_rating, f.feedback_comment, f.created_at AS feedback_at,
      (SELECT COUNT(*)::int FROM issue_status_history h WHERE h.issue_id=i.id AND h.new_status='Reopened') AS reopen_events,
      (SELECT COUNT(*)::int FROM issue_resolution_evidence e WHERE e.issue_id=i.id) AS evidence_count
    FROM issues i JOIN categories c ON c.id=i.category_id LEFT JOIN departments d ON d.id=i.department_id
    LEFT JOIN issue_feedback f ON f.issue_id=i.id
    WHERE i.is_public=TRUE AND i.latitude IS NOT NULL AND i.longitude IS NOT NULL
      AND i.status <> 'Rejected' AND ($1::timestamptz IS NULL OR i.submitted_at >= $1)
      AND ($2::timestamptz IS NULL OR i.submitted_at < $2::timestamptz + interval '1 day')
      AND ($3::int IS NULL OR i.department_id=$3)`, values);
  const inside = rows.filter((r) => pointInRing(Number(r.longitude), Number(r.latitude), ring));
  const records = inside.filter((r)=>!start||new Date(r.submitted_at)>=start).filter((r)=>!end||new Date(r.submitted_at)<end);
  const previousRecords = compare ? inside.filter((r)=>new Date(r.submitted_at)>=previousStart&&new Date(r.submitted_at)<start) : [];
  const surveyRes = await query('SELECT latitude, longitude, service_rating, response_rating, work_quality_rating FROM locality_satisfaction_surveys WHERE ($1::timestamptz IS NULL OR created_at >= $1) AND ($2::timestamptz IS NULL OR created_at < $2::timestamptz + interval \'1 day\')', [dateFrom || null, dateTo || null]);
  const surveys = surveyRes.rows.filter((r) => pointInRing(Number(r.longitude), Number(r.latitude), ring));
  const done = records.filter((r) => ['Resolved', 'Closed'].includes(r.status));
  const pending = records.filter((r) => ['Pending', 'Verified'].includes(r.status));
  const ongoing = records.filter((r) => ['Assigned', 'In Progress'].includes(r.status));
  const now = Date.now();
  const overdue = records.filter((r) => !['Resolved', 'Closed'].includes(r.status) && (r.sla_status === 'breached' || (r.resolution_due_at && new Date(r.resolution_due_at).getTime() < now)));
  const resolutionHours = done.filter((r) => r.resolved_at && r.submitted_at).map((r) => (new Date(r.resolved_at) - new Date(r.submitted_at)) / 36e5).filter(Number.isFinite).sort((a,b)=>a-b);
  const avg = (xs) => xs.length ? xs.reduce((a,b)=>a+b,0)/xs.length : null;
  const median = (xs) => xs.length ? (xs.length%2 ? xs[(xs.length-1)/2] : (xs[xs.length/2-1]+xs[xs.length/2])/2) : null;
  const ratings = records.filter((r)=>r.service_rating != null);
  const coverage = { complaints: records.length, ratings: ratings.length, resolution_durations: resolutionHours.length };
  const resolutionPct = records.length ? done.length * 100 / records.length : null;
  const previousResolved=previousRecords.filter(r=>['Resolved','Closed'].includes(r.status)).length;
  const previousResolution=previousRecords.length?previousResolved*100/previousRecords.length:null;
  const delta=resolutionPct!=null&&previousResolution!=null?resolutionPct-previousResolution:null;
  const trend=delta==null?{status:'insufficient_data',message:'Historical comparison requires records in both the selected and preceding periods.',previous_period_total:previousRecords.length}:{status:'available',direction:delta>0?'improving':delta<0?'declining':'unchanged',resolution_percentage_change:delta,current_period_total:records.length,previous_period_total:previousRecords.length,current_resolution_percentage:resolutionPct,previous_resolution_percentage:previousResolution,from:previousStart.toISOString().slice(0,10),to:new Date(start.getTime()-86400000).toISOString().slice(0,10)};
  const efficiencyPct = done.filter((r)=>r.resolved_at && r.resolution_due_at && new Date(r.resolved_at) <= new Date(r.resolution_due_at)).length;
  const efficiency = resolutionHours.length ? efficiencyPct * 100 / resolutionHours.length : null;
  const surveyRatings=surveys.map(r=>Number(r.service_rating));
  const satisfactionEvidence=[...ratings.map(r=>Number(r.service_rating)),...surveyRatings];
  const satisfaction = satisfactionEvidence.length >= 5 ? avg(satisfactionEvidence) * 20 : null;
  const reopened = records.filter((r)=>Number(r.reopen_count)>0 || Number(r.reopen_events)>0).length;
  const quality = done.length ? (done.length-reopened)*100/done.length : null;
  const accountability = records.length ? (records.length-overdue.length)*100/records.length : null;
  const components = [resolutionPct, efficiency, quality, satisfaction, accountability];
  const score = components.every((v)=>v!=null) ? Math.round(resolutionPct*.25 + efficiency*.2 + quality*.25 + satisfaction*.2 + accountability*.1) : null;
  const group = (key) => {const m=new Map(); for(const r of records){const n=r[key]||'Unassigned';m.set(n,(m.get(n)||[]).concat(r));}return [...m].map(([name,rs])=>({name,total:rs.length,resolved:rs.filter(x=>['Resolved','Closed'].includes(x.status)).length,pending:rs.filter(x=>!['Resolved','Closed'].includes(x.status)).length,overdue:rs.filter(x=>overdue.includes(x)).length,average_resolution_hours:avg(rs.filter(x=>x.resolved_at).map(x=>(new Date(x.resolved_at)-new Date(x.submitted_at))/36e5))}));};
  return { area:{type:'Polygon',coordinates:[ring]}, period:{from:dateFrom||null,to:dateTo||null}, score:{value:score,scale:100,status:score==null?'insufficient_data':'available',formula:'resolution×25% + efficiency×20% + quality×25% + satisfaction×20% + accountability×10%',components:{resolution:resolutionPct,efficiency,quality,satisfaction,accountability},coverage:{...coverage,locality_survey_responses:surveys.length}}, work:{total:records.length,resolved:done.length,pending:pending.length,ongoing:ongoing.length,overdue:overdue.length,resolution_percentage:resolutionPct}, efficiency:{average_resolution_hours:avg(resolutionHours),median_resolution_hours:median(resolutionHours),resolved_within_deadline_percentage:efficiency}, quality:{reopened,repeated_complaints:records.filter(r=>Number(r.reopen_events)>0).length,feedback_count:records.filter(r=>r.feedback_comment).length,quality_score:quality}, satisfaction:{status:satisfaction==null?'insufficient_data':'available',ratings_count:satisfactionEvidence.length,complaint_feedback_responses:ratings.length,minimum_ratings_required:5,average_rating:satisfactionEvidence.length?avg(satisfactionEvidence):null,positive:satisfactionEvidence.filter(r=>r>=4).length,neutral:satisfactionEvidence.filter(r=>r===3).length,negative:satisfactionEvidence.filter(r=>r<=2).length,locality_survey_status:surveys.length>=5?'available':'insufficient_data',locality_survey_response_count:surveys.length,locality_survey_average_rating:surveys.length?avg(surveyRatings):null,department_response_average_rating:avg(surveys.filter(r=>r.response_rating!=null).map(r=>Number(r.response_rating))),work_quality_average_rating:avg(surveys.filter(r=>r.work_quality_rating!=null).map(r=>Number(r.work_quality_rating))),population_coverage:'Participating CivicFix users only'}, accountability:{overdue:overdue.length,long_pending:records.filter(r=>!['Resolved','Closed'].includes(r.status)&&Date.now()-new Date(r.submitted_at).getTime()>30*864e5).length,departments:group('department_name')}, distribution:{categories:group('category_name'),departments:group('department_name'),localities:group('locality')}, trend,evidence:records.map(r=>({complaint_reference:r.complaint_reference,status:r.status,submitted_at:r.submitted_at,resolved_at:r.resolved_at,department:r.department_name,category:r.category_name,sla_status:r.sla_status,has_resolution_evidence:Number(r.evidence_count)>0,service_rating:r.service_rating})) };
};

const submitAreaSatisfaction = async ({userId, latitude, longitude, serviceRating, responseRating, workQualityRating}) => {
  const coords=[latitude,longitude,serviceRating,responseRating||null,workQualityRating||null];
  if(!Number.isFinite(latitude)||!Number.isFinite(longitude)||latitude < -90||latitude>90||longitude < -180||longitude>180||!Number.isInteger(serviceRating)||serviceRating<1||serviceRating>5) throw new AppError('Valid coordinates and service rating from 1 to 5 are required.',400,'INVALID_SURVEY');
  const {rows}=await query(`INSERT INTO locality_satisfaction_surveys(user_id,latitude,longitude,service_rating,response_rating,work_quality_rating) VALUES($1,$2,$3,$4,$5,$6) ON CONFLICT(user_id,latitude,longitude) DO UPDATE SET service_rating=EXCLUDED.service_rating,response_rating=EXCLUDED.response_rating,work_quality_rating=EXCLUDED.work_quality_rating,created_at=NOW() RETURNING id,created_at`,[userId,...coords]);
  return rows[0];
};

module.exports = { analyzeArea, validatePolygon, submitAreaSatisfaction };
