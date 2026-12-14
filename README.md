# map-layer-inspector

mapsforge(.map) 벡터 맵의 헤더와 줌 레벨별 layer 구조를 출력합니다.

## 실행
```
mvn -q compile exec:java -Dexec.args="korea.map"            # 전체 줌, 3x3 타일 샘플
mvn -q compile exec:java -Dexec.args="korea.map 2 14"       # 줌 14만, 5x5 타일
```
