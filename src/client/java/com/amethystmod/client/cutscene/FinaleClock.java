package com.amethystmod.client.cutscene;

/** Film ticks to the original keyed clips and spell score. See directors-cut.js. */
final class FinaleClock {
	private static final int[] FILM = {0,100,184,260,720,860,1080,1320,1440,1540};
	private static final int[] SCORE = {0,72,101,110,201,290,440,565,600,700};

	static double score(double t) {
		for(int i=1;i<FILM.length;i++) {
			if(t<=FILM[i])return SCORE[i-1]+(t-FILM[i-1])*(SCORE[i]-SCORE[i-1])/(FILM[i]-FILM[i-1]);
		}
		return t-840;
	}

	// Same time basis as passage(now - entry) in the HTML player.
	static double passageAge(double film, double entry) {
		return score(film) - score(entry);
	}

	static double ease(double t,double a,double b) {
		double u=Math.clamp((t-a)/(b-a),0,1);
		return u*u*(3-2*u);
	}
}
