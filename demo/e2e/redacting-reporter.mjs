// Prints results with every query string, token-like value, cookie value and demo password removed. Playwright puts
// URLs and typed values into its error messages.
const redact = (value) => String(value ?? '')
  // eslint-disable-next-line no-control-regex
  .replace(/\u001b\[[0-9;]*m/g, '')
  .replace(/[?#][^\s"')]+/g, '?***')
  .replace(/eyJ[A-Za-z0-9._-]+/g, '***')
  .replace(/(__Host-[A-Za-z]+|JSESSIONID|KC_[A-Z_]+|AUTH_SESSION_ID|KEYCLOAK_[A-Z_]+)=[^;\s"']+/g, '$1=***')
  .replace(/[a-z]+-demo-\d{4}/g, '***');

export default class RedactingReporter {
  counts = { passed: 0, failed: 0, skipped: 0 };

  onTestEnd(test, result) {
    const status = result.status === 'passed' || result.status === 'skipped' ? result.status : 'failed';
    this.counts[status] += 1;
    console.log(`${status.toUpperCase()} [${test.parent.project()?.name}] ${redact(test.title)} (${Math.round(result.duration / 1000)} s)`);
    for (const note of result.annotations.filter((entry) => entry.description)) console.log(`    ${redact(note.type)}: ${redact(note.description)}`);
    for (const error of result.errors) console.log(redact(error.stack ?? error.message ?? error.value));
  }

  onError(error) {
    this.counts.failed += 1;
    console.log(redact(error.stack ?? error.message ?? error.value));
  }

  onEnd(result) {
    const { passed, failed, skipped } = this.counts;
    console.log(`${passed} passed, ${failed} failed, ${skipped} skipped: ${result.status}`);
  }

  printsToStdio() {
    return true;
  }
}
