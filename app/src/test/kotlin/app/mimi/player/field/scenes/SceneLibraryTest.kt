package app.mimi.player.field.scenes

import app.mimi.player.field.ui.*
import org.junit.Assert.*
import org.junit.Test

class SceneLibraryTest {
    private fun album(id:String,n:Int,group:String=id,order:Int=0,cover:String?=null) = FieldAlbum(
        id, "$group · $id", List(n) { FieldItem("t$it", "同名", (it+1)*1000L) },
        cover=cover,game=group,albumOrder=order,
    )

    @Test fun addressIncludesAlbumEvenWithMatchingTrackIdsAndTitles() {
        val catalog=FieldCatalog.create(FieldLibrary.Soundtracks,listOf(
            album("second",42,"work",2,"cover-b"),album("first",72,"work",1,"cover-a"),
            album("empty",0,"work",0),album("lone",1,cover="cover-b"),
        ))
        val index=Library(catalog)
        assertEquals(115,index.count)
        assertArrayEquals(intArrayOf(0,114),index.starts)
        assertEquals(listOf("cover-a","cover-b"),index.keys)
        val game=index.games.first()
        assertEquals(listOf(0,72),game.sections.map{it.first})
        assertEquals(listOf(72,42),game.sections.map{it.size})
        assertEquals(0,game.tracks[71].art)
        assertEquals(1,game.tracks[72].art)
        assertEquals(0,game.tracks[72].index)
        assertEquals(41,game.tracks.last().index)
        assertEquals(Position(0,113),catalog.find("second","t41"))
        assertEquals(FieldOpen.Game("work","second"),catalog.open(catalog.position(0,113)))
        assertEquals(FieldOpen.Album("lone"),catalog.open(catalog.position(1,0)))
    }

    @Test fun deepSelectionSurvivesSwitchAndReordering() {
        val memory=FieldMemory()
        fun make(prefix:Int) = FieldCatalog.create(FieldLibrary.Soundtracks,listOf(
            album("one",prefix,"merged",1),album("two",5000,"merged",2),album("three",1),
        ))
        val old=make(8)
        memory.save(old,old.position(0,5007),intArrayOf(5007,0),memory.hiddenGeneration)
        val new=make(16)
        val restored=new.prepareScene(memory,FieldNow("three","t0",true))
        assertEquals(Position(0,5015),new.position(restored.selection))
        val data=Library(new)
        assertEquals(4999,data.games[0].tracks[5015].index)
        assertEquals(0,(-2).wrap(1))
        assertEquals(5015,(-1).wrap(5016))
        assertEquals(0,5016.wrap(5016))
    }

    @Test fun largeShelfIndexesAllTitlesButDoesNotLoadAssets() {
        val catalog=FieldCatalog.create(FieldLibrary.Works,List(3000){album("w$it",3)},9)
        val index=Library(catalog)
        assertEquals(9000,index.count)
        assertEquals(listOf<String?>(null),index.keys)
        assertEquals(8997,index.starts.last())
        assertEquals(FieldOpen.Work("w2999","t2"),catalog.open(catalog.position(2999,2)))
        assertTrue(Library(FieldCatalog.create(FieldLibrary.Favorites,emptyList())).games.isEmpty())
    }

    @Test fun lockDropsPrivateSelectionsAndRejectsStaleCallbacks() {
        val secret=FieldCatalog.create(FieldLibrary.Works,listOf(album("w",2)),12)
        val visible=FieldCatalog.create(FieldLibrary.Soundtracks,listOf(album("v",4)))
        val memory=FieldMemory()
        val epoch=memory.hiddenGeneration
        memory.save(secret,secret.position(0,1),intArrayOf(1),epoch)
        memory.save(visible,visible.position(0,2),intArrayOf(2),epoch)
        assertNotNull(memory.restore(secret))
        memory.clearHidden()
        memory.save(secret,secret.position(0,1),intArrayOf(1),epoch)
        assertNull(memory.restore(secret))
        assertEquals(Position(0,2),memory.restore(visible)?.selected)
    }

    @Test fun sixThemesAndStableNativeFallback() {
        val supported=listOf("native","table","garden","rail","wind","pixel","tide")
        assertEquals(supported,ShelfScene.entries.map{it.code})
        assertEquals(7,ShelfScene.labels.distinct().size)
        assertEquals(ShelfScene.Native,ShelfScene.resolve("harp"))
        assertEquals("素纸清音",ShelfScene.resolve("native").title)
        supported.forEachIndexed{i,code->assertEquals(listOf(-1,0,1,2,3,5,6)[i],ShelfScene.resolve(code).model)}
        assertEquals(ShelfScene.Native,ShelfScene.resolve(null))
        assertEquals(ShelfScene.Native,ShelfScene.resolve("unknown"))
    }

    @Test fun overlappingBoxesResolveAtTheFingerprint() {
        fun card(depth:Float):Touch {
            val z=1f/depth
            return Touch(30f,30f,0f,depth.toDouble(),0,false,0,
                floatArrayOf(10f,0f,z,60f,15f,z,51f,61f,z,0f,44f,z))
        }
        assertEquals(2.0,card(2f).depthAt(44f,20f),.001)
        assertEquals(2.0,card(2f).depthAt(7f,37f),.001)
        assertTrue(card(2f).depthAt(25f,30f)<card(4f).depthAt(25f,30f))
        assertTrue(card(2f).depthAt(4f,3f).isInfinite())
    }

    @Test fun railSeamIsContinuousInBothDirections() {
        for(count in listOf(1,2,3,5,7,9,19,24,25,26,50,114,5000)){
            val loop=CarrierLoop(count)
            val slots=minOf(count,loop.seats)
            val before=loop.point(loop.position((slots-1)/2+.499999))
            val after=loop.point(loop.position(-(slots/2)-.499999))
            assertTrue("loop seam for $count", (after-before).length()<.001)
            for(j in -4..4){
                val a=loop.point(loop.position(j+.499999))
                val b=loop.point(loop.position(j+1-.499999))
                assertTrue("moving link $j of $count", (a-b).length()<.001)
            }
        }
    }

    @Test fun croppedFramebufferAndTouchProjectionShareTheSamePixelOrigin() {
        for(i in 0..6)for(height in listOf(380,870,1221,1770,2331)) {
            val frame=CameraWindow(i,height)
            assertTrue(frame.top>0 && frame.bottom>0)
            assertEquals(frame.virtualHeight,frame.bottom+height+frame.top)
            for(y in listOf(0,1,height/2,height-1)) {
                val glY=frame.virtualHeight-(frame.top+y)-frame.bottom
                assertEquals(y,height-glY)
            }
        }
    }
}
