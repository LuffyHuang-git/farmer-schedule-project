const EARTH_RADIUS_METERS = 6371000.0;
export const SQ_METERS_PER_FEN = 969.917355;

export function calculatePolygonAreaSqMeters(points) {
  if (!Array.isArray(points) || points.length < 3) return 0;
  const refLatRad = (points.reduce((acc, p) => acc + Number(p.lat), 0) / points.length) * Math.PI / 180;
  const cosRefLat = Math.cos(refLatRad);

  const projected = points.map((p) => {
    const x = (Number(p.lng) * Math.PI / 180) * EARTH_RADIUS_METERS * cosRefLat;
    const y = (Number(p.lat) * Math.PI / 180) * EARTH_RADIUS_METERS;
    return [x, y];
  });

  let sum = 0;
  for (let i = 0; i < projected.length; i++) {
    const [x1, y1] = projected[i];
    const [x2, y2] = projected[(i + 1) % projected.length];
    sum += x1 * y2 - x2 * y1;
  }
  return Math.abs(sum) / 2;
}

export function calculatePolygonAreaFen(points) {
  const m2 = calculatePolygonAreaSqMeters(points);
  return m2 > 0 ? m2 / SQ_METERS_PER_FEN : 0;
}

export function distanceKm(lat1, lng1, lat2, lng2) {
  const dLat = (lat2 - lat1) * Math.PI / 180;
  const dLng = (lng2 - lng1) * Math.PI / 180;
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(lat1 * Math.PI / 180) *
      Math.cos(lat2 * Math.PI / 180) *
      Math.sin(dLng / 2) ** 2;
  const c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
  return (EARTH_RADIUS_METERS * c) / 1000;
}
