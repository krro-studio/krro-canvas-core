package top.kzre.krro.canvas.core.layer;

import top.kzre.krro.canvas.core.Rect;
import top.kzre.krro.util.tile.CanvasUtils;

import java.util.Set;

@Deprecated
public final class LayerUtils {

    private LayerUtils() {}

    @Deprecated
    public static Rect transformAABB(
            float minX, float minY,
            float maxX, float maxY,
            float[] mat2d) {
       return new Rect(minX, minY, maxX, maxY).transform(mat2d);
    }

    @Deprecated
    public static Set<Long> canvasTiles(int tileSize, int canvasW, int canvasH) {
        return CanvasUtils.canvasTiles(tileSize, canvasW, canvasH);
    }


    @Deprecated
    public static Set<Long> aabbTiles(int tileSize,
                                      double minX, double minY,
                                      double maxX, double maxY) {
       return CanvasUtils.aabbTiles(tileSize, minX, minY, maxX, maxY);
    }

    /**
     * 仅保留与给定矩形区域相交的瓦片。
     *
     * @param tiles    原始瓦片键集合
     * @param tileSize 瓦片边长（像素）
     * @param x        裁剪区域左上角 x 坐标（含）
     * @param y        裁剪区域左上角 y 坐标（含）
     * @param width    裁剪区域宽度
     * @param height   裁剪区域高度
     * @return 裁剪后的瓦片集合
     */
    @Deprecated
    public static Set<Long> clipTiles(Set<Long> tiles, int tileSize,
                                      float x, float y, float width, float height) {
        return CanvasUtils.clipTiles(tiles, tileSize, x, y, width, height);
    }

    /**
     * 仅保留与 (0,0) 为起点、宽高为 width×height 的矩形相交的瓦片。
     */
    @Deprecated
    public static Set<Long> clipTiles(Set<Long> tiles, int tileSize,
                                      float width, float height) {
        return CanvasUtils.clipTiles(tiles, tileSize, width, height);
    }

    @Deprecated
    public static Set<Long> clipTilesAABB(Set<Long> tiles, int tileSize,
                                      float minX, float minY, float maxX, float maxY) {
        return CanvasUtils.clipTilesAABB(tiles, tileSize, minX, minY, maxX, maxY);
    }

    @Deprecated
    public static Set<Long> transformTile(
            Long tileKey,
            int tileSize,
            float[] mat2d) {
        return CanvasUtils.transformTile(tileKey, tileSize, mat2d);
    }

    @Deprecated
    public static Set<Long> transformTiles(
            Set<Long> localDirtyTiles,
            int tileSize,
            float[] mat2d) {
       return   CanvasUtils.transformTiles(localDirtyTiles, tileSize, mat2d);

    }


}