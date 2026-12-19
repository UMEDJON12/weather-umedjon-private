package com.umedjon.weather

enum class WeatherArt { CLEAR, PARTLY, CLOUD, FOG, DRIZZLE, RAIN, ICE, SNOW, STORM, HAIL }

data class WeatherCondition(val label:Int,val art:WeatherArt,val intensity:Int=1) {
    companion object {
        private val table=mapOf(
            0 to WeatherCondition(R.string.w_clear,WeatherArt.CLEAR),
            1 to WeatherCondition(R.string.w_mainly,WeatherArt.PARTLY),
            2 to WeatherCondition(R.string.w_partly,WeatherArt.PARTLY,2),
            3 to WeatherCondition(R.string.w_cloudy,WeatherArt.CLOUD),
            45 to WeatherCondition(R.string.w_fog,WeatherArt.FOG),
            48 to WeatherCondition(R.string.w_rime_fog,WeatherArt.FOG,2),
            51 to WeatherCondition(R.string.w_drizzle_light,WeatherArt.DRIZZLE),
            53 to WeatherCondition(R.string.w_drizzle_medium,WeatherArt.DRIZZLE,2),
            55 to WeatherCondition(R.string.w_drizzle_heavy,WeatherArt.DRIZZLE,3),
            56 to WeatherCondition(R.string.w_drizzle_ice_light,WeatherArt.ICE),
            57 to WeatherCondition(R.string.w_drizzle_ice_heavy,WeatherArt.ICE,2),
            61 to WeatherCondition(R.string.w_rain_light,WeatherArt.RAIN),
            63 to WeatherCondition(R.string.w_rain,WeatherArt.RAIN,2),
            65 to WeatherCondition(R.string.w_rain_heavy,WeatherArt.RAIN,3),
            66 to WeatherCondition(R.string.w_freezing_rain,WeatherArt.ICE,2),
            67 to WeatherCondition(R.string.w_ice_rain_heavy,WeatherArt.ICE,3),
            71 to WeatherCondition(R.string.w_snow_light,WeatherArt.SNOW),
            73 to WeatherCondition(R.string.w_snow,WeatherArt.SNOW,2),
            75 to WeatherCondition(R.string.w_snow_heavy,WeatherArt.SNOW,3),
            77 to WeatherCondition(R.string.w_grains,WeatherArt.SNOW),
            80 to WeatherCondition(R.string.w_shower_light,WeatherArt.RAIN),
            81 to WeatherCondition(R.string.w_showers,WeatherArt.RAIN,2),
            82 to WeatherCondition(R.string.w_shower_heavy,WeatherArt.RAIN,3),
            85 to WeatherCondition(R.string.w_snow_showers,WeatherArt.SNOW),
            86 to WeatherCondition(R.string.w_snow_shower_heavy,WeatherArt.SNOW,3),
            95 to WeatherCondition(R.string.w_storm,WeatherArt.STORM),
            96 to WeatherCondition(R.string.w_hail,WeatherArt.HAIL),
            97 to WeatherCondition(R.string.w_storm_heavy,WeatherArt.STORM,3),
            99 to WeatherCondition(R.string.w_hail_heavy,WeatherArt.HAIL,3)
        )
        fun of(code:Int?)=table[code]
    }
}
