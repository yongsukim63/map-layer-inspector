import org.mapsforge.core.model.BoundingBox;
import org.mapsforge.core.model.LatLong;
import org.mapsforge.core.model.Tag;
import org.mapsforge.core.model.Tile;
import org.mapsforge.core.util.MercatorProjection;
import org.mapsforge.map.datastore.MapReadResult;
import org.mapsforge.map.datastore.PointOfInterest;
import org.mapsforge.map.datastore.Way;
import org.mapsforge.map.reader.MapFile;
import org.mapsforge.map.reader.header.MapFileException;
import org.mapsforge.map.reader.header.MapFileInfo;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/**
 * mapsforge(.map) 벡터 맵의 레이어 구조 분석기.
 *
 * 사용법: MapLayerInspector [file.map] [radius=1|all] [zoom]
 *   file.map : 생략 시 DEFAULT_MAP_FILE 에 적힌 맵을 분석
 *   radius : 중심 타일 기준 주변 타일 반경 (1 → 3x3 타일 샘플링)
 *            all 이면 맵 전체 영역을 스캔 (zoom 필수)
 *   zoom   : 지정 시 해당 줌 레벨만 분석, 생략 시 min~max 전체
 */
public class MapLayerInspector {

    static final String USAGE = "사용법: MapLayerInspector [file.map] [radius=1|all] [zoom]";

    /** 인자 없이 실행할 때 분석할 맵 파일의 경로를 적어 두는 파일. PC마다 다르므로 저장소에 넣지 않는다. */
    static final String DEFAULT_MAP_FILE = "default-map.txt";

    /** mapsforge 는 음수를 피하려고 OSM layer 값에 5를 더해 저장한다. */
    static final int LAYER_OFFSET = 5;

    /** 사용자 입력 오류. 스택 트레이스 없이 메시지만 출력한다. */
    static class InputException extends Exception {
        InputException(String message) {
            super(message);
        }
    }

    /** 한 줌 레벨의 레이어별 통계 */
    static class ZoomStats {
        int tiles, waterTiles;
        final SortedMap<Byte, Integer> wayCount = new TreeMap<>();
        final SortedMap<Byte, Integer> poiCount = new TreeMap<>();
        final SortedMap<Byte, Map<String, Integer>> wayKeys = new TreeMap<>();
        final SortedMap<Byte, Map<String, Integer>> poiKeys = new TreeMap<>();
    }

    public static void main(String[] args) {
        try {
            run(args);
        } catch (InputException e) {
            System.err.println("오류: " + e.getMessage());
            System.err.println(USAGE);
            System.exit(1);
        } catch (MapFileException e) {
            System.err.println("오류: 맵 파일을 읽을 수 없습니다. 손상되었거나 mapsforge 형식이 아닐 수 있습니다. ("
                    + e.getMessage() + ")");
            System.exit(1);
        }
    }

    static void run(String[] args) throws InputException {
        if (args.length > 3) {
            throw new InputException("인자는 3개까지 쓸 수 있습니다.");
        }
        File file = new File(args.length >= 1 ? args[0] : defaultMap());
        if (!file.isFile()) {
            throw new InputException("맵 파일을 찾을 수 없습니다: " + file.getAbsolutePath());
        }
        boolean fullScan = args.length >= 2 && args[1].equalsIgnoreCase("all");
        int radius = args.length >= 2 && !fullScan ? parseInt("radius", args[1]) : 1;
        if (radius < 0) {
            throw new InputException("radius 는 0 이상이어야 합니다: " + radius);
        }
        Integer onlyZoom = args.length >= 3 ? parseInt("zoom", args[2]) : null;
        if (fullScan && onlyZoom == null) {
            throw new InputException("전체 스캔(all)은 zoom 을 함께 지정해야 합니다. 예: all 14");
        }

        MapFile mapFile = new MapFile(file);
        try {
            MapFileInfo info = mapFile.getMapFileInfo();
            if (onlyZoom != null && (onlyZoom < info.zoomLevelMin || onlyZoom > info.zoomLevelMax)) {
                throw new InputException("zoom " + onlyZoom + " 은(는) 이 맵의 범위("
                        + info.zoomLevelMin + " ~ " + info.zoomLevelMax + ")를 벗어났습니다.");
            }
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
            if (fullScan) {
                System.out.println("=== 레이어 구조 (맵 전체 영역) ===");
            } else {
                System.out.printf("=== 레이어 구조 (샘플 중심: %.5f, %.5f / 반경 %d 타일) ===%n",
                        center.latitude, center.longitude, radius);
                System.out.println("※ 중심 주변만 읽은 결과라 일부 layer 가 빠질 수 있습니다. 전체 스캔: all <zoom>");
            }

            for (int z = zMin; z <= zMax; z++) {
                ZoomStats stats = fullScan
                        ? scanAll(mapFile, info, z)
                        : scanAround(mapFile, info, center, z, radius);
                printZoom(z, stats);
            }
        } finally {
            mapFile.close();
        }
    }

    static String defaultMap() throws InputException {
        try {
            String path = Files.readString(Path.of(DEFAULT_MAP_FILE)).replace("\uFEFF", "").trim();
            if (!path.isEmpty()) return path;
        } catch (IOException e) {
            // 아래에서 안내한다.
        }
        throw new InputException("맵 파일을 지정하거나 " + DEFAULT_MAP_FILE + " 에 기본 맵의 경로를 적어 주세요.");
    }

    static int parseInt(String name, String value) throws InputException {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new InputException(name + " 값이 올바른 정수가 아닙니다: " + value);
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
        System.out.println("타일 크기     : " + info.tilePixelSize);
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

    /** 중심 타일 주변 (2*radius+1)² 타일을 읽는다. */
    static ZoomStats scanAround(MapFile mapFile, MapFileInfo info, LatLong center, int zoom, int radius) {
        byte z = (byte) zoom;
        int max = (1 << zoom) - 1;
        int r = Math.min(radius, max); // 맵 밖의 타일은 읽지 않도록 제한
        int cx = MercatorProjection.longitudeToTileX(center.longitude, z);
        int cy = MercatorProjection.latitudeToTileY(center.latitude, z);
        return scanTiles(mapFile, info, z,
                Math.max(0, cx - r), Math.min(max, cx + r),
                Math.max(0, cy - r), Math.min(max, cy + r));
    }

    /** 헤더의 BBox 에 걸치는 모든 타일을 읽는다. */
    static ZoomStats scanAll(MapFile mapFile, MapFileInfo info, int zoom) {
        byte z = (byte) zoom;
        BoundingBox bb = info.boundingBox;
        return scanTiles(mapFile, info, z,
                MercatorProjection.longitudeToTileX(bb.minLongitude, z),
                MercatorProjection.longitudeToTileX(bb.maxLongitude, z),
                MercatorProjection.latitudeToTileY(bb.maxLatitude, z),
                MercatorProjection.latitudeToTileY(bb.minLatitude, z));
    }

    static ZoomStats scanTiles(MapFile mapFile, MapFileInfo info, byte z,
                               int xMin, int xMax, int yMin, int yMax) {
        ZoomStats s = new ZoomStats();
        for (int x = xMin; x <= xMax; x++) {
            for (int y = yMin; y <= yMax; y++) {
                Tile tile = new Tile(x, y, z, info.tilePixelSize);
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
            System.out.printf("  %s : way %d, poi %d%n", layerLabel(layer),
                    s.wayCount.getOrDefault(layer, 0), s.poiCount.getOrDefault(layer, 0));
            printTopKeys("    way 태그 키", s.wayKeys.get(layer));
            printTopKeys("    poi 태그 키", s.poiKeys.get(layer));
        }
    }

    static String layerLabel(byte stored) {
        int osm = stored - LAYER_OFFSET;
        return "OSM layer " + (osm > 0 ? "+" : "") + osm + " (저장값 " + stored + ")";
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
