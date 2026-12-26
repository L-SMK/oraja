package bms.player.beatoraja;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import bms.player.beatoraja.ir.IRScoreData;
import bms.player.beatoraja.select.ScoreDataCache;
import bms.player.beatoraja.song.SongData;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RivalDataAccessorTest {
	@TempDir
	Path temporaryDirectory;

	@Test
	void offlineRefreshReadsLocalRivalsOnce() throws Exception {
		var db = new ScoreDatabaseAccessor(temporaryDirectory.resolve("local.DB").toString());
		db.createTable();
		var info = new PlayerInformation();
		info.setId("42");
		info.setName("Local");
		info.setRank("");
		db.setInformation(info);
		var rivals = new RivalDataAccessor();
		rivals.updateRivals(null, temporaryDirectory);
		rivals.updateRivals(null, temporaryDirectory);
		assertEquals(1, rivals.getRivalCount());
		assertEquals("Local", rivals.getRivalInformation(0).getName());
		SongData song = new SongData();
		song.setSha256("a".repeat(64));
		ScoreData online = new ScoreData();
		online.setSha256(song.getSha256());
		online.setPlayer("Local");
		online.setNotes(1);
		online.setPassnotes(1);
		online.setEpg(1);
		online.setClear(ClearType.Normal.id);
		rivals.updateAllRivalsScores(new IRScoreData[]{new IRScoreData(online)}, song, 0);
		assertNull(db.getScoreData(song.getSha256(), 0));
		rivals.updateRivals(null, temporaryDirectory.resolve("offline"));
		assertEquals(1, rivals.getRivalCount());
	}

    @Test
    void rankingResponseMatchesOnlyTheNamedRival() {
        ScoreData alice = new ScoreData();
        alice.setPlayer("Alice");
        alice.setEpg(100);
        ScoreData bob = new ScoreData();
        bob.setPlayer("Bob");
        bob.setEpg(200);
        IRScoreData[] scores = {new IRScoreData(alice), new IRScoreData(bob)};

        assertEquals(
                400,
                RivalDataAccessor.findRivalScore(scores, "Bob").getExscore()
        );
        assertNull(RivalDataAccessor.findRivalScore(scores, "Carol"));
    }

	@Test
	void updatesTheBackingDatabaseBeforeRefreshingTheCache() throws Exception {
		String hash = "a".repeat(64);
		ScoreDatabaseAccessor database = new ScoreDatabaseAccessor(
				temporaryDirectory.resolve("rival.db").toString()
		);
		database.createTable();
		SongData song = new SongData();
		song.setSha256(hash);
		ScoreDataCache cache = new ScoreDataCache() {
			@Override
			protected ScoreData readScoreDatasFromSource(SongData target, int lnmode) {
				return database.getScoreData(target.getSha256(), lnmode);
			}

			@Override
			protected void readScoreDatasFromSource(
					ScoreDatabaseAccessor.ScoreDataCollector collector,
					SongData[] songs,
					int lnmode
			) {
				database.getScoreDatas(collector, songs, lnmode);
			}
		};
		ScoreData score = new ScoreData();
		score.setSha256(hash);
		score.setMode(0);
		score.setPlayer("Alice");
		score.setClear(ClearType.Normal.id);
		score.setEpg(123);
		score.setNotes(123);
		score.setPassnotes(123);
		score.setMinbp(0);

		RivalDataAccessor.updateRivalScore(
				new IRScoreData(score), database, cache, song, 0
		);

		assertEquals(246, cache.readScoreData(song, 0).getExscore());
	}
}
