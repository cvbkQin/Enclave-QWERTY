package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.engine.RimeSession
import cn.enclavekb.enclave.logic.engine.EngineSession

/** :engine 的 RimeSession 套成 :logic 的 EngineSession。 */
class RimeSessionAdapter(val session: RimeSession) : EngineSession {
    override val isAlive: Boolean get() = session.isAlive
    override fun processKey(keycode: Int) = session.processKey(keycode)
    override fun commit() = session.commit()
    override fun preedit() = session.preedit()
    override fun input() = session.input()
    override fun candidates(start: Int, limit: Int) = session.candidates(start, limit)
    override fun completePreedit(index: Int) = session.completePreedit(index)
    override fun selectCandidate(index: Int) = session.selectCandidate(index)
    override fun deleteCandidate(index: Int) = session.deleteCandidate(index)
    override fun clear() = session.clear()
    override fun property(name: String) = session.property(name)
    override fun destroy() = session.destroy()
}
