/** Why a call failed, as far as the client tells the user something different about it. */
export type ErrorCause = 'logged-out' | 'unreachable' | 'no-connection' | 'other';

/** Status 0: no response received. Without status: unusable response or error in the client. */
export function errorCause(status: number | undefined): ErrorCause {
  switch (status) {
    case 401:
      return 'logged-out';
    case 502:
    case 503:
    case 504:
      return 'unreachable';
    case 0:
      return 'no-connection';
    default:
      return 'other';
  }
}
