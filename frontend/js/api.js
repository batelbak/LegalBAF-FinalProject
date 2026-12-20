// כל התקשורת עם הבאקנד עוברת מכאן. שאר הקוד לא קורא ל-fetch ישירות.

export class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }

  /** השרת קיים אבל החלק הזה במערכת עוד לא מומש. */
  get notImplemented() {
    return this.status === 501;
  }

  get offline() {
    return this.status === 0;
  }
}

async function request(method, path, body) {
  let response;
  try {
    response = await fetch('/api' + path, {
      method,
      headers: body ? { 'Content-Type': 'application/json' } : {},
      body: body ? JSON.stringify(body) : undefined,
    });
  } catch {
    throw new ApiError(0, 'The server is not reachable.');
  }
  const data = await response.json().catch(() => null);
  if (!response.ok) {
    throw new ApiError(response.status, data?.message || response.statusText);
  }
  return data;
}

const id = caseId => encodeURIComponent(caseId);

export const api = {
  health: () => request('GET', '/health'),
  cases: () => request('GET', '/cases'),
  /** טוען תיק מ-HUDOC לפי קישור או מזהה: מוריד, מחלץ ושומר. מחזיר את התיק ({id, title, ...}). */
  importCase: url => request('POST', '/cases', { url }),
  caseDetails: caseId => request('GET', `/cases/${id(caseId)}`),
  /** מצב א': הטענות האמיתיות מפסק הדין והשקילה של השופט, כרצף אירועים. */
  hearing: (caseId, demo = false, language = 'en') => request('GET', `/cases/${id(caseId)}/hearing?demo=${demo}&language=${language}`),
  tippingPoints: caseId => request('GET', `/cases/${id(caseId)}/tipping-points`),
  /** demo: סוכנים ושופט מזויפים בשרת — בלי מודל, בלי ניתוח אמיתי, לא נשמר. */
  startSimulation: (caseId, rounds, demo = false) => request('POST', '/simulations', { caseId, rounds, demo }),
  counterArguments: (caseId, side, text) => request('POST', '/strategy', { caseId, side, text }),
  /**
   * הטיעונים של המשתמש לשני הצדדים: הסוכנים מקשרים, השופט שוקל, ומוחזר דיון באותו פורמט של מצב א'.
   * demo: קישור וציונים מזויפים, בלי מודל.
   */
  userHearing: (facts, applicant, government, demo = false, language = 'en') =>
    request('POST', '/user-hearing', { facts, applicant, government, demo, language }),
  /** דיון אינטראקטיבי. כל קריאה מחזירה { hearingId, events (חדשים בלבד), tippingPoints }. */
  openInteractive: (facts, side, demo = false, language = 'en') => request('POST', '/interactive', { facts, side, demo, language }),
  argueInteractive: (hearingId, text) => request('POST', `/interactive/${id(hearingId)}/argument`, { text }),
  closeInteractive: hearingId => request('POST', `/interactive/${id(hearingId)}/close`),
};
