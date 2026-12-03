package top.kzre.krro.canvas.core.layer;

import top.kzre.colorutils.blend.Blend;
import top.kzre.colorutils.color.RGB;
import top.kzre.krro.canvas.core.Mask;
import top.kzre.krro.canvas.core.NoMask;
import top.kzre.krro.canvas.core.Rect;
import top.kzre.krro.util.math.KMath;
import top.kzre.krro.util.pool.FloatsHolder;
import top.kzre.krro.util.pool.FloatsPool;
import top.kzre.krro.util.pool.PoolManagers;
import top.kzre.krro.util.tile.Tile;
import top.kzre.krro.util.tile.TiledCanvas;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.RecursiveAction;

/**
 * 像素级混合器 —— 将源画布通过仿射变换混合到目标画布。
 *
 * <p><b>只保留通用的逐像素采样路径</b>：每个 dirty tile 内，按逆矩阵把 dst
 * 像素中心映射到 src 坐标，做最近邻或双线性采样，再逐像素合成。没有任何
 * 「不透明 → memcpy」「全 tile memcpy」这类命中率低、容易出 bug 的快路径。</p>
 *
 * <p><b>裁剪</b>：不再依赖外部传入 imageMin/Max。以 {@code [0,imageWidth) ×
 * [0,imageHeight)} 为 src 有效边界：</p>
 * <ul>
 *   <li>tile 级：用 {@code viewMat2d} 把 image 四角投影到 dst 空间得 AABB，
 *       完全落在 AABB 外的 tile 直接跳过；</li>
 *   <li>像素级：逆变换得到 src 浮点坐标，越出 image 边界的像素直接跳过。
 *       旋转/缩放时 AABB 是保守的，像素级检查保证正确性。</li>
 * </ul>
 *
 * <p><b>坐标约定</b>：dst 像素 {@code (x,y)} 的中心取 {@code (x+0.5, y+0.5)}；
 * 逆变换得到 src 浮点坐标 {@code (srcX,srcY)}，也是 src 像素中心坐标系。
 * 最近邻取 {@code floor(srcX)}；双线性取 {@code u = srcX - 0.5, sx0 = floor(u)}。</p>
 */
public class CanvasBlitter {
    private static final float[] IDENTITY_MATRIX = KMath.mat2dIdentity();
    private static final FloatsPool pool4f;
    private static final float EPSILON = 1e-6f;

    static {
        FloatsHolder holder = PoolManagers.floats().getHolder();
        pool4f = holder.getPool(4);
    }

    private final String blendMode;
    private final float opacity;
    private final Set<Long> dirtyTiles;
    private final int imageWidth;
    private final int imageHeight;
    private final Mask mask;
    private final boolean subpixel;
    private final float[] viewMat2d;
    private final int viewWidth;
    private final int viewHeight;
    private final TiledCanvas dst;
    private final TiledCanvas src;
    private final float[] viewMat2DInv;

    public CanvasBlitter(String blendMode, float opacity, Set<Long> dirtyTiles,
                         int imageWidth, int imageHeight, Mask mask, boolean subpixel,
                         float[] viewMat2d, int viewWidth, int viewHeight,
                         TiledCanvas dst, TiledCanvas src) {
        this.blendMode = blendMode;
        this.opacity = opacity;
        this.dirtyTiles = dirtyTiles;
        this.imageWidth = imageWidth;
        this.imageHeight = imageHeight;
        this.mask = mask;
        this.subpixel = subpixel;
        this.viewMat2d = viewMat2d;
        this.viewMat2DInv = KMath.mat2dInv(viewMat2d);
        this.viewWidth = viewWidth;
        this.viewHeight = viewHeight;
        this.dst = dst;
        this.src = src;
    }

    // ═══════════════════════════════════════════════
    // Getters
    // ═══════════════════════════════════════════════

    public String getBlendMode() { return blendMode; }
    public float getOpacity() { return opacity; }
    public Set<Long> getDirtyTiles() { return dirtyTiles; }
    public int getImageWidth() { return imageWidth; }
    public int getImageHeight() { return imageHeight; }
    public Mask getMask() { return mask; }
    public boolean isSubpixel() { return subpixel; }
    public float[] getViewMat2d() { return viewMat2d; }
    public int getViewWidth() { return viewWidth; }
    public int getViewHeight() { return viewHeight; }
    public TiledCanvas getDst() { return dst; }
    public TiledCanvas getSrc() { return src; }
    public float[] getViewMat2DInv() { return viewMat2DInv; }

    // ═══════════════════════════════════════════════
    // 主入口
    // ═══════════════════════════════════════════════

    public void blit() {
        if (dirtyTiles == null || dirtyTiles.isEmpty()) return;
        if (dst == null || src == null) return;
        if (dst.getChannels() != 4 || src.getChannels() != 4) {
            throw new IllegalStateException("CanvasBlitter only supports RGBA (4 channels)");
        }
        // 矩阵不可逆（退化为零面积），直接跳过
        if (viewMat2DInv == null) return;

        Rect imageAabb = computeImageAabbInDst();

        List<RecursiveAction> tasks = new ArrayList<>(dirtyTiles.size());
        for (long tileKey : dirtyTiles) {
            tasks.add(new BlitTask(tileKey, imageAabb));
        }
        try {
            ForkJoinTask.invokeAll(tasks);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * 用正变换把 image 的四角变换到 dst 空间，返回 AABB。
     * <p>AABB 是保守的——旋转时比实际区域大，但不会漏算。像素级是否
     * 落在 image 内由逐像素逆变换边界检查决定。</p>
     */
    private Rect computeImageAabbInDst() {
        float[] m = viewMat2d;
        float a = m[0], b = m[2], c = m[4];
        float d = m[1], e = m[3], f = m[5];

        float w = imageWidth;
        float h = imageHeight;

        float x0 = c;
        float y0 = f;
        float x1 = a * w + c;
        float y1 = d * w + f;
        float x2 = b * h + c;
        float y2 = e * h + f;
        float x3 = a * w + b * h + c;
        float y3 = d * w + e * h + f;

        double minX = Math.min(Math.min(x0, x1), Math.min(x2, x3));
        double minY = Math.min(Math.min(y0, y1), Math.min(y2, y3));
        double maxX = Math.max(Math.max(x0, x1), Math.max(x2, x3));
        double maxY = Math.max(Math.max(y0, y1), Math.max(y2, y3));
        return new Rect(minX, minY, maxX, maxY);
    }

    // ═══════════════════════════════════════════════
    // 任务
    // ═══════════════════════════════════════════════

    private final class BlitTask extends RecursiveAction {
        private final long tileKey;
        private final Rect imageAabb;

        BlitTask(long tileKey, Rect imageAabb) {
            this.tileKey = tileKey;
            this.imageAabb = imageAabb;
        }

        @Override
        protected void compute() {
            int tileSize = dst.getTileSize();
            int channels = dst.getChannels();

            int tileX = TiledCanvas.unpackTx(tileKey);
            int tileY = TiledCanvas.unpackTy(tileKey);
            int x0 = tileX * tileSize;
            int y0 = tileY * tileSize;
            int x1 = Math.min(x0 + tileSize, viewWidth);
            int y1 = Math.min(y0 + tileSize, viewHeight);

            // ── tile 级预筛选：完全在 image 的 dst AABB 外则跳过 ──
            if (x1 <= imageAabb.minX || x0 >= imageAabb.maxX
                    || y1 <= imageAabb.minY || y0 >= imageAabb.maxY) {
                return;
            }

            float[] inv = viewMat2DInv;
            if (inv == null) return;

            Tile dstTile = dst.ensureTile(tileX, tileY);
            float[] dstData = dstTile.getPixelsForWrite();

            boolean noMask = (mask == NoMask.INSTANCE);

            float a = inv[0], b = inv[2], c = inv[4];
            float d = inv[1], e = inv[3], f = inv[5];

            float[] srcColor = pool4f.acquire();
            float[] s00 = subpixel ? pool4f.acquire() : null;
            float[] s10 = subpixel ? pool4f.acquire() : null;
            float[] s01 = subpixel ? pool4f.acquire() : null;
            float[] s11 = subpixel ? pool4f.acquire() : null;

            try {
                for (int y = y0; y < y1; y++) {
                    int localY = TiledCanvas.local(y, tileSize);
                    int rowBase = localY * tileSize * channels;

                    // dst 像素 (x0, y) 中心逆变换到 src 空间
                    float srcX = a * (x0 + 0.5f) + b * (y + 0.5f) + c;
                    float srcY = d * (x0 + 0.5f) + e * (y + 0.5f) + f;

                    for (int x = x0; x < x1; x++) {
                        // ── 像素级裁剪：采样点必须落在 image 内 ──
                        if (srcX < 0f || srcX >= imageWidth || srcY < 0f || srcY >= imageHeight) {
                            srcX += a;
                            srcY += d;
                            continue;
                        }

                        int localX = TiledCanvas.local(x, tileSize);
                        int dstIdx = rowBase + localX * channels;

                        // ── 采样源像素 ──
                        if (subpixel) {
                            // 像素中心约定：像素 i 的中心在 i+0.5，故 u = srcX - 0.5
                            float u = srcX - 0.5f;
                            float v = srcY - 0.5f;
                            if (u < 0f) u = 0f;
                            if (v < 0f) v = 0f;
                            int sx0 = (int) Math.floor(u);
                            int sy0 = (int) Math.floor(v);
                            float fx = u - sx0;
                            float fy = v - sy0;

                            src.getPixel(sx0, sy0, s00);
                            src.getPixel(sx0 + 1, sy0, s10);
                            src.getPixel(sx0, sy0 + 1, s01);
                            src.getPixel(sx0 + 1, sy0 + 1, s11);

                            RGB.preMultiAlpha(s00);
                            RGB.preMultiAlpha(s10);
                            RGB.preMultiAlpha(s01);
                            RGB.preMultiAlpha(s11);

                            if (s00[3] == 0 && s10[3] == 0 && s01[3] == 0 && s11[3] == 0) {
                                Arrays.fill(srcColor, 0f);
                            }
                            else {
                                for (int i = 0; i < 4; i++) {
                                    float top = s00[i] + (s10[i] - s00[i]) * fx;
                                    float bot = s01[i] + (s11[i] - s01[i]) * fx;
                                    srcColor[i] = top + (bot - top) * fy;
                                }
                                RGB.invPreMultiAlpha(srcColor);
                            }
                        } else {
                            // 最近邻：srcX 是 dst 像素中心在 src 空间的坐标，
                            // 直接 floor 即为所属像素（identity 时 floor(x+0.5)=x）
                            int sx = (int) Math.floor(srcX);
                            int sy = (int) Math.floor(srcY);
                            src.getPixel(sx, sy, srcColor);
                        }

                        float aSrc = srcColor[3] * opacity;
                        if (aSrc < EPSILON) {
                            srcX += a;
                            srcY += d;
                            continue;
                        }

                        if (!noMask) {
                            aSrc *= mask.getValue(srcX, srcY);
                            if (aSrc < EPSILON) {
                                srcX += a;
                                srcY += d;
                                continue;
                            }
                        }
                        srcColor[3] = aSrc;

                        Blend.blendWithAlpha(blendMode,
                                dstData, dstIdx,
                                dstData, dstIdx,
                                srcColor, 0);

                        srcX += a;
                        srcY += d;
                    }
                }
            } finally {
                pool4f.release(srcColor);
                if (subpixel) {
                    pool4f.release(s00);
                    pool4f.release(s10);
                    pool4f.release(s01);
                    pool4f.release(s11);
                }
            }
        }
    }

    // ═══════════════════════════════════════════════
    // Builder
    // ═══════════════════════════════════════════════

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private String blendMode = Blend.NORMAL;
        private float opacity = 1.0f;
        private Set<Long> dirtyTiles;
        private int imageWidth;
        private int imageHeight;
        private Mask mask = NoMask.INSTANCE;
        private boolean subpixel = false;
        private float[] viewMat2d = IDENTITY_MATRIX;
        private int viewWidth;
        private int viewHeight;
        private TiledCanvas dst;
        private TiledCanvas src;

        public Builder blendMode(String blendMode) {
            this.blendMode = blendMode;
            return this;
        }

        public Builder opacity(float opacity) {
            this.opacity = opacity;
            return this;
        }

        public Builder dirtyTiles(Set<Long> dirtyTiles) {
            this.dirtyTiles = dirtyTiles;
            return this;
        }

        public Builder imageSize(int width, int height) {
            this.imageWidth = width;
            this.imageHeight = height;
            return this;
        }

        public Builder mask(Mask mask) {
            this.mask = (mask == null) ? NoMask.INSTANCE : mask;
            return this;
        }

        public Builder subpixel(boolean subpixel) {
            this.subpixel = subpixel;
            return this;
        }

        public Builder viewMat2d(float[] viewMat2d) {
            this.viewMat2d = viewMat2d;
            return this;
        }

        public Builder viewSize(int width, int height) {
            this.viewWidth = width;
            this.viewHeight = height;
            return this;
        }

        public Builder dst(TiledCanvas dst) {
            this.dst = dst;
            return this;
        }

        public Builder src(TiledCanvas src) {
            this.src = src;
            return this;
        }

        public CanvasBlitter build() {
            if (dst == null) throw new IllegalStateException("dst is required");
            if (src == null) throw new IllegalStateException("src is required");
            if (viewWidth <= 0) throw new IllegalStateException("viewWidth must be positive");
            if (viewHeight <= 0) throw new IllegalStateException("viewHeight must be positive");
            if (blendMode == null) throw new IllegalStateException("blendMode must not be null");
            if (opacity < 0f || opacity > 1f)
                throw new IllegalStateException("opacity must be in [0,1]: " + opacity);
            if (viewMat2d == null) throw new IllegalStateException("viewMat2d must not be null");
            if (dirtyTiles == null) throw new IllegalStateException("dirtyTiles must not be null");
            if (imageWidth <= 0) throw new IllegalStateException("imageWidth must be positive");
            if (imageHeight <= 0) throw new IllegalStateException("imageHeight must be positive");
            return new CanvasBlitter(blendMode, opacity, dirtyTiles, imageWidth, imageHeight,
                    mask, subpixel, viewMat2d, viewWidth, viewHeight, dst, src);
        }
    }
}