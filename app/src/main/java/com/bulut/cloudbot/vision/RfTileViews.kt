package com.bulut.cloudbot.vision

/** Same trained detector on overlapping views, remapped to the original frame.
 * Clipped objects at artificial crop edges cannot become gesture targets. */
internal object RfTileViews {
    fun regions(w:Int,h:Int):List<Region> {
        if(w<640 || h<480)return emptyList()
        val tw=w*3/5;val th=h*3/5
        return listOf(Region(0,0,tw,th),Region(w-tw,0,tw,th),
            Region(0,h-th,tw,th),Region(w-tw,h-th,tw,th))
    }
    fun remap(d:RfDetection,r:Region,w:Int,h:Int):RfDetection? {
        val b=d.bounds
        if(!b.inside(r.width,r.height))return null
        val mx=maxOf(2,r.width/100);val my=maxOf(2,r.height/100)
        if((r.x>0 && b.x<mx) || (r.y>0 && b.y<my) ||
            (r.x+r.width<w && b.x+b.width>r.width-mx) ||
            (r.y+r.height<h && b.y+b.height>r.height-my)) return null
        val global=Region(r.x+b.x,r.y+b.y,b.width,b.height)
        return d.copy(bounds=global).takeIf { global.inside(w,h) }
    }
    fun merge(all:List<RfDetection>):List<RfDetection> {
        val kept=mutableListOf<RfDetection>()
        for(d in all.sortedByDescending { it.score }) {
            if(kept.none { it.classId==d.classId && sameObject(it.bounds,d.bounds) })kept.add(d)
        }
        return kept.take(384)
    }
}
