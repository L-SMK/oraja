package bms.player.beatoraja;

import java.io.File;
import java.nio.file.*;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.stream.Stream;

import com.badlogic.gdx.utils.Array;

import bms.player.beatoraja.ScoreDatabaseAccessor.ScoreDataCollector;
import bms.player.beatoraja.external.ScoreDataImporter;
import bms.player.beatoraja.ir.*;
import bms.player.beatoraja.select.ScoreDataCache;
import bms.player.beatoraja.song.SongData;

/**
 * ライバルデータ管理用
 * 
 * @author exch
 */
public final class RivalDataAccessor {
	private static final Logger logger = LoggerFactory.getLogger(RivalDataAccessor.class);

	/**
	 * ライバル情報
	 */
	private volatile PlayerInformation[] rivals = new PlayerInformation[0];
	/**
	 * ライバルスコアデータキャッシュ
	 */
	private volatile ScoreDataCache[] rivalcaches = new ScoreDataCache[0];
	/**
	 * Databases backing each cache. Kept index-aligned with rivals so a
	 * successful chart-ranking response can update the active rival cache.
	 */
	private volatile ScoreDatabaseAccessor[] rivaldatabases = new ScoreDatabaseAccessor[0];

	/**
	 * ライバル情報を取得する
	 * 
	 * @param index インデックス
	 * @return ライバル情報
	 */
	public PlayerInformation getRivalInformation(int index) {
		return index >= 0 && index < rivals.length ? rivals[index] : null;
	}
	
	/**
	 * ライバルスコアデータキャッシュを取得する
	 * 
	 * @param index インデックス
	 * @return ライバルスコアデータキャッシュ
	 */
	public ScoreDataCache getRivalScoreDataCache(int index) {
		return index >= 0 && index < rivalcaches.length ? rivalcaches[index] : null;
	}
	
	/**
	 * ライバル数を取得する
	 * 
	 * @return ライバル数
	 */
	public int getRivalCount() {
		return rivals.length;
	}

	public void updateAllRivalsScores(IRScoreData[] scores, SongData song, int lnmode) {
		if (scores == null || song == null) {
			return;
		}
		PlayerInformation[] currentRivals = rivals;
		ScoreDataCache[] currentCaches = rivalcaches;
		ScoreDatabaseAccessor[] currentDatabases = rivaldatabases;
		int count = Math.min(currentRivals.length,
				Math.min(currentCaches.length, currentDatabases.length));
		for (int index = 0; index < count; index++) {
			IRScoreData score = findRivalScore(scores, currentRivals[index].getName());
			if (score == null) {
				continue;
			}
			updateRivalScore(score, currentDatabases[index], currentCaches[index], song, lnmode);
		}
	}

	static void updateRivalScore(IRScoreData score, ScoreDatabaseAccessor database,
			ScoreDataCache cache, SongData song, int lnmode) {
		database.setScoreData(score.convertToScoreData());
		cache.update(song, lnmode);
	}

	static IRScoreData findRivalScore(IRScoreData[] scores, String playerName) {
		if (scores == null || playerName == null) {
			return null;
		}
		return Stream.of(scores)
				.filter(Objects::nonNull)
				.filter(score -> playerName.equals(score.player))
				.findFirst()
				.orElse(null);
	}

	public void update(MainController main) {
		if(main.getIRStatus().length > 0) {
			if(main.getIRStatus()[0].config.isImportscore()) {
				main.getIRStatus()[0].config.setImportscore(false);
				try {
					IRResponse<IRScoreData[]> scores = main.getIRStatus()[0].connection.getPlayData(main.getIRStatus()[0].player, null);
					if(scores.isSucceeded()) {
						ScoreDataImporter scoreimport = new ScoreDataImporter(new ScoreDatabaseAccessor(main.getConfig().getPlayerpath() + File.separatorChar + main.getConfig().getPlayername() + File.separatorChar + "score.db"));
						scoreimport.importScores(convert(scores.getData()), main.getIRStatus()[0].config.getIrname());

						logger.info("IRからのスコアインポート完了");
					} else {
						logger.warn("IRからのスコアインポート失敗 : {}", scores.getMessage());
					}					
				} catch (Throwable e) {
					e.printStackTrace();
				}
			}
		}
		updateRivals(main.getIRStatus().length == 0 ? null : main.getIRStatus()[0], Paths.get("rival"));
	}

	void updateRivals(MainController.IRStatus status, Path directory) {
		IRPlayerData[] players = new IRPlayerData[0];
		if (status != null && status.config.isImportrival()) {
			try {
				IRResponse<IRPlayerData[]> response = status.connection.getRivals();
				if (response.isSucceeded() && response.getData() != null) {
					players = response.getData();
				} else {
					logger.warn("IR rival list unavailable, using local databases");
				}
			} catch (RuntimeException e) {
				logger.warn("IR rival request failed, using local databases", e);
			}
		}
		try {
			// ライバルスコアデータベース作成
			// TODO 別のクラスに移動
			if (players.length == 0 && !Files.isDirectory(directory)) return;
			Files.createDirectories(directory);

			// ライバルキャッシュ作成
			Array<PlayerInformation> rivals = new Array<PlayerInformation>();
			Array<ScoreDataCache> rivalcaches = new Array<ScoreDataCache>();
			Array<ScoreDatabaseAccessor> rivaldatabases = new Array<ScoreDatabaseAccessor>();

			if(status != null && status.config.isImportrival()) {
				for(IRPlayerData irplayer : players) {
					final PlayerInformation rival = new PlayerInformation();
					rival.setId(irplayer.id);
					rival.setName(irplayer.name);
					rival.setRank(irplayer.rank);
					final ScoreDatabaseAccessor scoredb = new ScoreDatabaseAccessor(directory.resolve(status.config.getIrname() + rival.getId() + ".db").toString());
					scoredb.createTable();
					scoredb.setInformation(rival);
					ScoreDataCache rivalcache = new ScoreDataCache() {

						@Override
						protected ScoreData readScoreDatasFromSource(SongData song, int lnmode) {
							return scoredb.getScoreData(song.getSha256(), song.hasAnyLongNote() ? lnmode : 0);
						}

						protected void readScoreDatasFromSource(ScoreDataCollector collector, SongData[] songs, int lnmode) {
							scoredb.getScoreDatas(collector,songs, lnmode);
						}
					};

					rivals.add(rival);
					rivalcaches.add(rivalcache);
					rivaldatabases.add(scoredb);
					new Thread(() -> {
						IRResponse<IRScoreData[]> scores = status.connection.getPlayData(irplayer, null);
						if(scores.isSucceeded()) {
							scoredb.setScoreData(convert(scores.getData()));
							rivalcache.clear();
							logger.info("IRからのライバルスコア取得完了 : {}", rival.getName());
						} else {
							logger.warn("IRからのライバルスコア取得失敗 : {}", scores.getMessage());
						}
					}).start();
				}
			}

			try (DirectoryStream<Path> paths = Files.newDirectoryStream(directory)) {
				for (Path p : paths) {
					boolean exists = false;
					for(PlayerInformation info : rivals) {
						if(status != null && p.getFileName().toString().equals(status.config.getIrname() + info.getId() + ".db")) {
							exists = true;
							break;
						}
					}
					if(exists) {
						continue;
					}

					if(Files.isRegularFile(p) && p.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".db")) {
						final ScoreDatabaseAccessor scoredb = new ScoreDatabaseAccessor(p.toString());
						PlayerInformation info = scoredb.getInformation();
						if(info != null) {
							rivals.add(info);
							rivalcaches.add(new ScoreDataCache() {

								@Override
								protected ScoreData readScoreDatasFromSource(SongData song, int lnmode) {
									return scoredb.getScoreData(song.getSha256(), song.hasAnyLongNote() ? lnmode : 0);
								}

								protected void readScoreDatasFromSource(ScoreDataCollector collector, SongData[] songs, int lnmode) {
									scoredb.getScoreDatas((song, score) -> {
										if(score != null) {
											score.setPlayer(info.getName());
										}
										collector.collect(song, score);
									},songs, lnmode);
								}
							});
							rivaldatabases.add(scoredb);
							logger.info("ローカルに保存されているライバルスコア取得完了 : {}", info.getName());
						}
					}
				}
			} catch (Exception e) {
				logger.warn("Failed to read local rivals", e);
			}
			if (rivals.size == 0 && this.rivals.length != 0) return;
			this.rivaldatabases = rivaldatabases.toArray(ScoreDatabaseAccessor.class);
			this.rivalcaches = rivalcaches.toArray(ScoreDataCache.class);
			this.rivals = rivals.toArray(PlayerInformation.class);
		} catch (Exception e) {
			logger.warn("Failed to refresh rivals", e);
		}
	}

	private ScoreData[] convert(IRScoreData[] irscores) {
		return Stream.of(irscores).map(IRScoreData::convertToScoreData).toArray(ScoreData[]::new);
	}
}
