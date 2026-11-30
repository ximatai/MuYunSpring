/** Local fixture data for the consumer example. */
export function demoAlerts(tenantId: string | undefined) {
  return tenantId === 'example-tenant'
    ? [{ id: 'helmet-01', textKey: 'business.example.safety-alert-helmet' }]
    : [];
}
