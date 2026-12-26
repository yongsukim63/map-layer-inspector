# map-layer-inspector

mapsforge(.map) 벡터 맵의 헤더와 줌 레벨별 layer 구조를 출력합니다.

## 준비
- JDK 11 이상 (Maven은 설치하지 않아도 됩니다. 첫 실행 때 Maven Wrapper가 자동으로 내려받습니다.)
- 분석할 `.map` 파일. 예: https://download.mapsforge.org/maps/v5/

## 실행
Windows (PowerShell / cmd):
```
.\mvnw.cmd -q compile exec:java "-Dexec.args=korea.map"            # 전체 줌, 3x3 타일 샘플
.\mvnw.cmd -q compile exec:java "-Dexec.args=korea.map 2 14"       # 줌 14만, 5x5 타일
.\mvnw.cmd -q compile exec:java "-Dexec.args=korea.map all 14"     # 줌 14, 맵 전체
```

macOS / Linux / Git Bash:
```
sh ./mvnw -q compile exec:java "-Dexec.args=korea.map 2 14"
```

맵 파일의 경로를 `default-map.txt`에 한 줄로 적어 두면 인자 없이 실행했을 때 그 맵을 분석합니다. 이 파일은 저장소에 올라가지 않습니다.

## 결과 읽는 법
- 기본 실행은 중심 주변 타일만 읽으므로 일부 layer가 빠질 수 있습니다. 정확한 구조는 `all <줌>`으로 확인하세요. 큰 맵은 줌이 높을수록 오래 걸립니다.
- mapsforge는 OSM layer 값에 5를 더해 저장합니다. `OSM layer 0 (저장값 5)`가 기본 지면입니다.
- 여러 타일에 걸친 객체는 타일마다 집계되므로, way/poi 수는 고유 객체 수가 아닙니다.
