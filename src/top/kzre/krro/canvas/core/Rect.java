package top.kzre.krro.canvas.core;

import top.kzre.krro.util.math.KMath;
import top.kzre.krro.util.pool.FloatsHolder;
import top.kzre.krro.util.pool.FloatsPool;
import top.kzre.krro.util.pool.PoolManagers;

// TODO 改名叫做 Bounds
public final class Rect {
    private static final FloatsPool F2;
    static {
        FloatsHolder holder = PoolManagers.floats().getHolder();
        F2 = holder.getPool(2);
    }

    public final double minX, minY, maxX, maxY;

    public Rect(double minX, double minY, double maxX, double maxY) {
        if (minX > maxX || minY > maxY)
            throw new IllegalArgumentException("Invalid rect bounds");
        this.minX = minX;
        this.minY = minY;
        this.maxX = maxX;
        this.maxY = maxY;
    }

    public boolean contains(double x, double y) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY;
    }

    public boolean intersects(Rect other) {
        return !(other.minX > maxX || other.maxX < minX ||
                other.minY > maxY || other.maxY < minY);
    }

    public double midX() {
        return (minX + maxX) * 0.5;
    }

    public double midY() {
        return (minY + maxY) * 0.5;
    }

    public double distToPointSq(double x, double y) {
        double dx = 0, dy = 0;
        if (x < minX) dx = minX - x;
        else if (x > maxX) dx = x - maxX;
        if (y < minY) dy = minY - y;
        else if (y > maxY) dy = y - maxY;
        return dx * dx + dy * dy;
    }

    public Rect transform(float[] mat2d) {
        float[] p0 = F2.acquire();
        float[] p1 = F2.acquire();
        float[] p2 = F2.acquire();
        float[] p3 = F2.acquire();
        float minXf = (float) minX;
        float minYf = (float) minY;
        float maxXf = (float) maxX;
        float maxYf = (float) maxY;

        Rect result;
        try {

            // 变换 4 个角
            KMath.mat2dTransformPoint(mat2d, minXf, minYf, p0);       // 左上
            KMath.mat2dTransformPoint(mat2d, maxXf, minYf, p1);       // 右上
            KMath.mat2dTransformPoint(mat2d, maxXf, maxYf, p2);       // 右下
            KMath.mat2dTransformPoint(mat2d, minXf, maxYf, p3);       // 左下

            // 取极值
            float outMinX = Math.min(Math.min(p0[0], p1[0]), Math.min(p2[0], p3[0]));
            float outMinY = Math.min(Math.min(p0[1], p1[1]), Math.min(p2[1], p3[1]));
            float outMaxX = Math.max(Math.max(p0[0], p1[0]), Math.max(p2[0], p3[0]));
            float outMaxY = Math.max(Math.max(p0[1], p1[1]), Math.max(p2[1], p3[1]));

            result = new Rect(outMinX, outMinY, outMaxX, outMaxY);
        } finally {
            F2.release(p0);
            F2.release(p1);
            F2.release(p2);
            F2.release(p3);
        }
        return result;
    }

    @Override
    public String toString() {
        return String.format("Rect[%.2f,%.2f,%.2f,%.2f]", minX, minY, maxX, maxY);
    }
}
