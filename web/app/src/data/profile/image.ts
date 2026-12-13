/**
 * A picture from the browser as a JPEG data URL, mirroring the Android app's
 * ProfileClient.encodeImage: cropped to the box's shape from the middle,
 * scaled down to it, and recompressed until it fits under the server's
 * 512 KB (480 KB here, for margin).
 */

/** avatar: 640×640; banner: 1600×900; cover: 640×640, the shape the server stores. */
const BOXES = { avatar: { w: 640, h: 640 }, banner: { w: 1600, h: 900 }, cover: { w: 640, h: 640 } } as const;

function loadImage(file: File): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const url = URL.createObjectURL(file);
    const img = new Image();
    img.onload = () => {
      URL.revokeObjectURL(url);
      resolve(img);
    };
    img.onerror = () => {
      URL.revokeObjectURL(url);
      reject(new Error('Unreadable image'));
    };
    img.src = url;
  });
}

export async function fileToProfileImage(file: File, kind: 'avatar' | 'banner' | 'cover'): Promise<string> {
  const box = BOXES[kind];
  const img = await loadImage(file);
  if (img.naturalWidth <= 0 || img.naturalHeight <= 0) throw new Error('Unreadable image');
  // Centre-crop to the box's aspect, then scale down to the box.
  const target = box.w / box.h;
  const w = img.naturalWidth;
  const h = img.naturalHeight;
  const [cw, ch] = w / h > target ? [Math.floor(h * target), h] : [w, Math.floor(w / target)];
  const sx = Math.floor((w - cw) / 2);
  const sy = Math.floor((h - ch) / 2);
  const canvas = document.createElement('canvas');
  canvas.width = Math.min(cw, box.w);
  canvas.height = Math.min(ch, box.h);
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('Unreadable image');
  ctx.drawImage(img, sx, sy, cw, ch, 0, 0, canvas.width, canvas.height);
  let quality = 0.88;
  let data = canvas.toDataURL('image/jpeg', quality);
  while (data.length > 480 * 1024 * 1.37 && quality > 0.3) {
    quality -= 0.1;
    data = canvas.toDataURL('image/jpeg', quality);
  }
  return data;
}
