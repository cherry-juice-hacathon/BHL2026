package pl.cherryjuice.otc.wallet

import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.protocol.*

class CoinSelectorTest {
    private fun id(n:Int)=Bytes.of(ByteArray(32){n.toByte()})
    private fun coin(n:Int,amount:ULong,state:CoinState=CoinState.AVAILABLE):LocalCoin =
        LocalCoin(Coin(id(n),0uL,Output(amount,id(n),id(n+1),id(99))),"otc-coin-"+n,state,0)

    @Test fun exactAndSmallestSingleCoin() {
        val coins=listOf(coin(1,100uL),coin(2,30uL),coin(3,40uL))
        val s=CoinSelector.select(coins,30uL,8)!!
        assertEquals(30uL,s.total); assertEquals(0uL,s.change)
        assertEquals(coins[1],s.inputs.single())
        assertEquals(10uL,CoinSelector.select(coins,90uL,8)!!.change)
    }
    @Test fun multiInputAndDeterministicOrder() {
        val coins=listOf(coin(1,20uL),coin(2,30uL),coin(3,50uL))
        val s=CoinSelector.select(coins,80uL,2)!!
        assertEquals(80uL,s.total)
        assertEquals(s,CoinSelector.select(coins.reversed(),80uL,2))
        assertEquals(s.inputs.map{it.coin.coinId}.sorted(),s.inputs.map{it.coin.coinId})
    }
    @Test fun lockedCoinsAndInputLimit() {
        val coins=listOf(coin(1,30uL),coin(2,50uL,CoinState.UNCERTAIN),coin(3,20uL))
        assertNull(CoinSelector.select(coins,60uL,8))
        assertNull(CoinSelector.select(coins,40uL,1))
        assertEquals(50uL,CoinSelector.select(coins,40uL,2)!!.total)
    }
    @Test fun overflowFailsClosed() {
        val coins=listOf(coin(1,ULong.MAX_VALUE-2uL),coin(2,4uL))
        assertNull(CoinSelector.select(coins,ULong.MAX_VALUE,2))
    }
}
