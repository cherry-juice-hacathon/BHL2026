package pl.cherryjuice.otc.issuer

import java.util.concurrent.CancellationException

/** Replace only an explicitly expired, unissued request; never retry recursively. */
internal suspend fun <T,R> submitMintWithRecovery(
    existing:T?, fresh:suspend ()->T, discard:()->Unit, submit:suspend (T)->R
):Pair<T,R> {
    suspend fun create():T=try { fresh() } catch(e:Exception) {
        if(e is CancellationException)throw e
        throw IllegalStateException("Nie udało się przygotować nowego zasilenia. Sprawdź połączenie i uprawnienia urządzenia.",e)
    }
    suspend fun send(request:T):R=submit(request)
    val pending=existing?:create()
    try { return pending to send(pending) }
    catch(e:IssuerHttpException) {
        if(e.status!=410)throw e
    }
    discard()
    val replacement=create()
    try { return replacement to send(replacement) }
    catch(e:IssuerHttpException) {
        if(e.status==410)throw IllegalStateException("Wyzwanie zasilenia ponownie wygasło. Spróbuj jeszcze raz.",e)
        throw e
    }
}
