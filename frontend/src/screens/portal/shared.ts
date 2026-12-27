import type { PortalCorrection, PortalVisit } from '../../api/portal';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';

/** The patient's line for a refused sign-in or setup. Never the backend's own message. */
export function portalErrorKey(err: unknown): MessageKey {
  switch (codeOf(err)) {
    case 'INVALID_CREDENTIALS':
    case 'VALIDATION_ERROR':
      return 'portal.login.invalid';
    case 'ACCOUNT_LOCKED':
    case 'RATE_LIMITED':
      return 'portal.error.wait';
    case 'CHALLENGE_FAILED':
    case 'CHALLENGE_UNAVAILABLE':
      return 'auth.error.turnstile';
    case 'NETWORK':
      return 'auth.error.network';
    default:
      return 'admin.error.generic';
  }
}

/** The patient's line for something that didn't load: to wait after too many reads, else `otherwise`. */
export function readErrorKey(err: unknown, otherwise: MessageKey = 'admin.loadError'): MessageKey {
  return codeOf(err) === 'PORTAL_VISITS_RATE_LIMITED' ? 'portal.visits.rateLimited' : otherwise;
}

/** The patient's line for a check that wasn't saved, when the dialog stays open. */
export function reviewErrorKey(err: unknown): MessageKey {
  switch (codeOf(err)) {
    case 'PORTAL_VISITS_RATE_LIMITED':
      return 'portal.visits.rateLimited';
    case 'DISPUTE_DETAIL_REQUIRED':
      return 'portal.review.detailRequired';
    case 'NETWORK':
      return 'auth.error.network';
    default:
      return 'admin.error.generic';
  }
}

/** The version that waits for the patient's check: the last correction, else the visit. */
export function newestVersion(visit: PortalVisit): PortalVisit | PortalCorrection {
  return visit.corrections.at(-1) ?? visit;
}
