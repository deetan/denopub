// The painting's page as a QR code (Android: ui/art/PaintingQr.kt).
import qrcode from 'qrcode-generator';
import { log } from '../log';

/** Largest side of the plate; a usual code (a 45-character link, 29 modules) comes out at 74 dp. */
const QR_MAX = 84;
/** The app is laid out in dp and zoomed ×2 on the 1080p TV. */
const PX_PER_DP = 2;
const QUIET = 4;

export interface Qr { canvas: HTMLCanvasElement; side: number }

/** One canvas pixel per module, shown at a whole number of screen pixels each; null if there is no link. */
export function makeQr(link: string | null): Qr | null {
  if (!link) return null;
  try {
    const q = qrcode(0, 'L');
    q.addData(link);
    q.make();
    const n = q.getModuleCount();
    const all = n + 2 * QUIET;
    const canvas = document.createElement('canvas');
    canvas.className = 'art-qr';
    canvas.width = all;
    canvas.height = all;
    const g = canvas.getContext('2d') as CanvasRenderingContext2D;
    g.fillStyle = '#e6e6e6'; // not white: a white plate glares in a dark room
    g.fillRect(0, 0, all, all);
    g.fillStyle = '#000';
    for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) if (q.isDark(y, x)) g.fillRect(x + QUIET, y + QUIET, 1, 1);
    const module = Math.max(2, Math.floor((QR_MAX * PX_PER_DP) / all));
    const side = (all * module) / PX_PER_DP;
    canvas.style.width = side + 'px';
    canvas.style.height = side + 'px';
    return { canvas, side };
  } catch (e) {
    log('art: no QR code for', link, (e as Error).message);
    return null;
  }
}
