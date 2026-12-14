import org.mapsforge.core.model.BoundingBox;
import org.mapsforge.core.model.LatLong;
import org.mapsforge.core.model.Tag;
import org.mapsforge.core.model.Tile;
import org.mapsforge.core.util.MercatorProjection;
import org.mapsforge.map.datastore.MapReadResult;
import org.mapsforge.map.datastore.PointOfInterest;
import org.mapsforge.map.datastore.Way;
import org.mapsforge.map.reader.MapFile;
import org.mapsforge.map.reader.header.MapFileInfo;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

/**
 * mapsforge(.map) 벡터 맵의 레이어 구조 분석기.
 *
 * 사용법: MapLayerInspector <file.map> [radius=1] [zoom]
 *   radius : 중심 타일 기준 주변 타일 반경 (1 → 3x3 타일 샘플링)
 *   zoom   : 지정 시 해당 줌 레벨만 분석, 생략 시 min~max 전체
 */
public class MapLayerInspector {

    /** 한 줌 레벨의 레이어별 통계 */
    static class ZoomStats {
        int tiles, waterTiles;
        final SortedMap<Byte, Integer> wayCount = new TreeMap<>();
        final SortedMap<Byte, Integer> poiCount = new TreeMap<>();
        final SortedMap<Byte, Map<String, Integer>> wayKeys = new TreeMap<>();
        final SortedMap<Byte, Map<String, Integer>> poiKeys = new TreeMap<>();
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("사용법: MapLayerInspector <file.map> [radius=1] [zoom]");
            System.exit(1);
        }
        File file = new File(args[0]);
        int radius = args.length >= 2 ? Integer.parseInt(args[1]) : 1;
        Integer onlyZoom = args.length >= 3 ? Integer.parseInt(args[2]) : null;

        MapFile mapFile = new MapFile(file);
        try {
            MapFileInfo info = mapFile.getMapFileInfo();
            printHeader(file, info);

            LatLong center = info.startPosition != null
                    ? info.startPosition
                    : info.boundingBox.getCenterPoint();

            int zMin = info.zoomLevelMin;
            int zMax = info.zoomLevelMax;
            if (onlyZoom != null) {
                zMin = zMax = onlyZoom;
            }

            System.out.println();
            System.out.printf("=== 레이어 구조 (샘플 중심: %.5f, %.5f / 반경 %d 타일) ===%n",
                    center.latitude, center.longitude, radius);

            for (int z = zMin; z <= zMax; z++) {
                ZoomStats stats = scanZoom(mapFile, info, center, z, radius);
                printZoom(z, stats);
            }
        } finally {
            mapFile.close();
        }
    }

    // ---------------------------------------------------------------- 헤더

    static void printHeader(File file, MapFileInfo info) {
        BoundingBox bb = info.boundingBox;
        System.out.println("=== 맵 파일 헤더 ===");
        System.out.println("파일          : " + file.getName() + " (" + info.fileSize + " bytes)");
        System.out.println("파일 버전     : " + info.fileVersion);
        System.out.println("생성일        : " + new Date(info.mapDate));
        System.out.println("투영법        : " + info.projectionName);
        System.out.println("타일 크기     : " + info.tilesize);
        System.out.println("서브파일 수   : " + info.numberOfSubFiles);
        System.out.println("줌 범위       : " + info.zoomLevelMin + " ~ " + info.zoomLevelMax);
        System.out.println("시작 줌       : " + info.startZoomLevel);
        System.out.println("언어          : " + info.languagesPreference);
        System.out.println("제작 도구     : " + info.createdBy);
        System.out.println("코멘트        : " + info.comment);
        System.out.println("디버그 정보   : " + info.debugFile);
        System.out.printf("영역(BBox)    : lat %.5f~%.5f, lon %.5f~%.5f%n",
                bb.minLatitude, bb.maxLatitude, bb.minLongitude, bb.maxLongitude);

        System.out.println();
        System.out.println("--- 헤더에 선언된 태그 키 (POI) ---");
        printTagKeySummary(info.poiTags);
        System.out.println("--- 헤더에 선언된 태그 키 (Way) ---");
        printTagKeySummary(info.wayTags);
    }

    static void printTagKeySummary(Tag[] tags) {
        if (tags == null) return;
        Map<String, Integer> keys = new TreeMap<>();
        for (Tag t : tags) keys.merge(t.key, 1, Integer::sum);
        System.out.println("  태그 총 " + tags.length + "개, 키 " + keys.size() + "종");
        System.out.println("  " + keys.entrySet().stream()
                .map(e -> e.getKey() + "(" + e.getValue() + ")")
                .collect(Collectors.joining(", ")));
    }

    // ---------------------------------------------------------------- 스캔

    static ZoomStats scanZoom(MapFile mapFile, MapFileInfo info, LatLong center, int zoom, int radius) {
        ZoomStats s = new ZoomStats();
        byte z = (byte) zoom;
        int max = (1 << zoom) - 1;
        int cx = MercatorProjection.longitudeToTileX(center.longitude, z);
        int cy = MercatorProjection.latitudeToTileY(center.latitude, z);

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                int x = cx + dx, y = cy + dy;
                if (x < 0 || y < 0 || x > max || y > max) continue;

                Tile tile = new Tile(x, y, z, info.tilesize);
                MapReadResult r = mapFile.readMapData(tile);
                if (r == null) continue;

                s.tiles++;
                if (r.isWater) s.waterTiles++;

                for (Way w : r.ways) {
                    s.wayCount.merge(w.layer, 1, Integer::sum);
                    Map<String, Integer> km = s.wayKeys.computeIfAbsent(w.layer, k -> new HashMap<>());
                    for (Tag t : w.tags) km.merge(t.key, 1, Integer::sum);
                }
                for (PointOfInterest p : r.pointOfInterests) {
                    s.poiCount.merge(p.layer, 1, Integer::sum);
                    Map<String, Integer> km = s.poiKeys.computeIfAbsent(p.layer, k -> new HashMap<>());
                    for (Tag t : p.tags) km.merge(t.key, 1, Integer::sum);
                }
            }
        }
        return s;
    }

    // ---------------------------------------------------------------- 출력

    static void printZoom(int zoom, ZoomStats s) {
        System.out.println();
        System.out.printf("[줌 %d] 읽은 타일 %d개 (물 타일 %d개)%n", zoom, s.tiles, s.waterTiles);

        SortedSet<Byte> layers = new TreeSet<>();
        layers.addAll(s.wayCount.keySet());
        layers.addAll(s.poiCount.keySet());

        if (layers.isEmpty()) {
            System.out.println("  (데이터 없음)");
            return;
        }
        for (byte layer : layers) {
            System.out.printf("  layer %+d : way %d, poi %d%n", layer,
                    s.wayCount.getOrDefault(layer, 0), s.poiCount.getOrDefault(layer, 0));
            printTopKeys("    way 태그 키", s.wayKeys.get(layer));
            printTopKeys("    poi 태그 키", s.poiKeys.get(layer));
        }
    }

    static void printTopKeys(String label, Map<String, Integer> keys) {
        if (keys == null || keys.isEmpty()) return;
        String top = keys.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(8)
                .map(e -> e.getKey() + "(" + e.getValue() + ")")
                .collect(Collectors.joining(", "));
        System.out.println(label + ": " + top);
    }
}
