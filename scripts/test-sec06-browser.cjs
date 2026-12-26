/* Local production-bundle checks. APIs and OSM tiles are fixtures; no external requests. */
const assert = require('node:assert/strict');
const { chromium } = require(process.env.SEC06_PLAYWRIGHT_MODULE || '../frontend/node_modules/playwright-core');
const base = 'https://dwadispo.localhost:8443';
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/a9sAAAAASUVORK5CYII=', 'base64');

(async () => {
  const browser = await chromium.launch({
    ...(process.env.SEC06_CHROME ? { executablePath: process.env.SEC06_CHROME } : {}),
    args: ['--disable-background-networking', '--host-resolver-rules=MAP dwadispo.localhost 127.0.0.1'],
  });
  try {
    const context = await browser.newContext({ ignoreHTTPSErrors: true, serviceWorkers: 'block',
      permissions: ['geolocation'], geolocation: { latitude: 31.63, longitude: -7.99, accuracy: 25 } });
    const violations = [], pageErrors = [], unexpected = [];
    let tiles = 0, uploads = 0;
    await context.exposeBinding('sec06Violation', (_, event) => violations.push(event));
    await context.addInitScript(() => {
      sessionStorage.setItem('access_token', 'local-browser-fixture');
      document.addEventListener('securitypolicyviolation', event => window.sec06Violation({
        directive: event.effectiveDirective, blocked: event.blockedURI, disposition: event.disposition,
      }));
    });
    await context.route('**/*', async route => {
      const url = new URL(route.request().url());
      if (/^[abc]\.tile\.openstreetmap\.org$/.test(url.hostname)) {
        tiles++;
        return route.fulfill({ contentType: 'image/png', body: png });
      }
      if (url.origin !== base) {
        unexpected.push(url.origin);
        return route.abort();
      }
      if (!url.pathname.startsWith('/api/')) return route.continue();
      const request = route.request();
      let body;
      if (url.pathname === '/api/auth/me') body = { id: 'local-patient', role: 'PATIENT',
        email: 'fixture@example.invalid', firstName: 'Test', lastName: 'Local', createdAt: '2026-01-01T00:00:00Z' };
      else if (url.pathname === '/api/pharmacies/nearby') body = [{ id: 'local-pharmacy', name: 'Pharmacie locale',
        latitude: 31.63, longitude: -7.99, distanceM: 20, address: 'Fixture', phone: null, openingHours: null }];
      else if (url.pathname === '/api/pharmacies/garde') body = { date: '2026-12-12', pharmacies: [] };
      else if (url.pathname.includes('/notifications')) body = url.pathname.includes('count') ? { count: 0 } : [];
      else if (url.pathname.endsWith('/profiles')) body = [];
      else if (url.pathname === '/api/v1/prescriptions' && request.method() === 'POST') {
        assert.equal(request.headers()['authorization'], 'Bearer local-browser-fixture');
        assert.match(request.headers()['content-type'], /multipart\/form-data/);
        uploads++;
        body = { id: 'local-prescription', status: 'UPLOADED', fileType: 'image/jpeg', sizeBytes: 100, createdAt: '2026-01-01T00:00:00Z' };
      } else {
        unexpected.push(url.pathname);
        return route.abort();
      }
      return route.fulfill({ contentType: 'application/json', body: JSON.stringify(body) });
    });
    const page = await context.newPage();
    page.on('pageerror', error => pageErrors.push(error.message));
    await page.goto(base + '/pharmacies');
    await page.getByRole('heading', { name: /Trouvez une pharmacie/ }).waitFor();
    await page.locator('.leaflet-tile-loaded').first().waitFor();
    await page.getByRole('button', { name: /Me localiser/ }).click();
    // The application asks for a fresh high-accuracy position (maximumAge=0).
    // Deliver a fresh emulated GPS update after the request, without a network provider.
    await context.setGeolocation({ latitude: 31.6301, longitude: -7.9901, accuracy: 25 });
    const position = await page.evaluate(() => new Promise(resolve => {
      navigator.geolocation.getCurrentPosition(
        value => resolve({ latitude: value.coords.latitude, accuracy: value.coords.accuracy }),
        error => resolve({ error: error.code }), { timeout: 3000 });
    }));
    assert.equal(position.latitude, 31.6301, 'Native geolocation returns the emulated GPS position');
    // Existing zoneless Angular page uses plain fields in its GPS callback.
    // A normal filter click lets Angular render those updated fields.
    await page.getByRole('button', { name: 'Toutes les pharmacies', exact: true }).click();
    try {
      await page.getByText(/Précision de localisation/).waitFor({ timeout: 10000 });
    } catch (error) {
      console.error('Geolocation diagnostics:', await page.evaluate(async () => ({
        secure: window.isSecureContext,
        permission: (await navigator.permissions.query({ name: 'geolocation' })).state,
        policy: document.featurePolicy?.allowsFeature('geolocation'),
        text: document.body.innerText.slice(-2000),
      })));
      throw error;
    }
    assert(tiles > 0, 'Map tiles must load from local fixtures');
    assert(await page.evaluate(() => window.isSecureContext), 'Geolocation requires a secure context');
    assert(await page.locator('.leaflet-interactive').count() > 0, 'Map markers render');
    console.log('PASS: Angular production, Leaflet/OSM fixtures and geolocation on HTTPS');

    // Exercise Angular lazy navigation (rather than only a direct page load).
    await page.getByRole('button', { name: /Ordonnances/ }).click();
    await page.locator('a[href="/scan"]').first().click();
    await page.getByRole('heading', { name: 'Scanner une ordonnance' }).waitFor();
    await page.getByTestId('file-input').setInputFiles({ name: 'local.png', mimeType: 'image/png', buffer: png });
    const preview = page.getByAltText('Aperçu de votre ordonnance');
    await preview.waitFor();
    await preview.evaluate(img => img.decode());
    assert.match(await preview.getAttribute('src'), /^blob:/);
    await page.getByTestId('consent').check();
    await page.getByTestId('submit').click();
    await page.getByRole('heading', { name: /Ordonnance envoyée/ }).waitFor();
    assert.equal(uploads, 1);
    await page.getByRole('button', { name: 'Envoyer une autre ordonnance' }).click();
    await page.getByTestId('file-input').setInputFiles({ name: 'local.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4\n%%EOF') });
    await page.getByText('Document PDF', { exact: false }).waitFor();
    assert.equal(await preview.count(), 0, 'PDF keeps its existing label-only preview');
    console.log('PASS: blob image preview, consent/upload with Bearer and PDF file selection');

    assert.deepEqual(unexpected, [], 'No unexpected API or external network requests');
    assert.deepEqual(pageErrors, [], 'No JavaScript regression');
    assert.deepEqual(violations, [], 'No CSP violations in existing user journeys');

    {
      await page.evaluate(() => {
        const script = document.createElement('script');
        script.textContent = 'window.sec06InlineExecuted = true';
        document.head.append(script);
      });
      await page.waitForTimeout(100);
      assert.equal(await page.evaluate(() => window.sec06InlineExecuted), undefined, 'Inline script must be blocked');
      assert(violations.some(v => v.disposition === 'enforce' && v.directive === 'script-src-elem'), 'CSP enforcement must be observed');
      console.log('PASS: effective CSP blocks an unapproved inline script');
    }
    await context.close();
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
