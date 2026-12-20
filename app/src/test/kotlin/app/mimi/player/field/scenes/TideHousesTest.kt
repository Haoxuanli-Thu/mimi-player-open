package app.mimi.player.field.scenes

import app.mimi.player.field.ui.*
import org.junit.Assert.*
import org.junit.Test

class TideHousesTest {
    private fun album(id:String,title:String,game:String?,order:Int=0) =
        FieldAlbum(id,title,List(2){ FieldItem("t$it","曲$it",1000L) },game=game,albumOrder=order)

    @Test fun singleAndMultiAlbumWorksCarryTheirGameIntoTheScene() {
        val catalog=FieldCatalog.create(FieldLibrary.Soundtracks,listOf(
            album("m1","海边小镇 · 兽道","海边小镇",1),
            album("m2","海边小镇 · 魔法森林","海边小镇",2),
            album("h1","山间电台 Original Soundtrack","山间电台"),
            album("x1","Untitled",null),
        ))
        val games=Library(catalog).games
        val mystia=games.single{it.name=="海边小镇"}
        assertEquals("game|海边小镇",mystia.id)
        assertEquals("海边小镇",mystia.work)
        // A single album keeps its own title on the shelf but is still found by its game.
        val hoshi=games.single{it.id=="h1"}
        assertEquals("山间电台 Original Soundtrack",hoshi.name)
        assertEquals("山间电台",hoshi.work)
        assertEquals("Untitled",games.single{it.id=="x1"}.work)
    }

    @Test fun defaultVariantDependsOnlyOnTheWorkName() {
        val names=listOf("潮汐","山谷","日出","地平线")
        val before=names.associateWith(TideHouses::variant)
        // Adding or reordering works never repaints a neighbour.
        val after=(listOf("新作品")+names.reversed()).associateWith(TideHouses::variant)
        for(n in names) assertEquals(before[n],after[n])
        assertTrue(before.values.all{it>=0})
        assertEquals(TideHouses.variant("潮汐"),TideHouses.variant(String("潮汐".toCharArray())))
    }
}
