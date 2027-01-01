package com.bulut.cloudbot.automation

import org.json.JSONObject

/** Local llama-server JSON grammar; the same schema was exercised with real Qwen weights. */
internal object AgentResponseSchema {
    fun plan():JSONObject=JSONObject("""{"type":"object","properties":{"goal":{"type":"string","enum":["HARVEST","PLANT","PRODUCE","FEED","COLLECT","FISH","SELL","ORDER","TOWN","EVENT","STOCK","NAVIGATE","WAIT"]},"safe":{"type":"boolean"},"gesture":{"type":"string","enum":["TAP","DRAG","WAIT"]},"item":{"type":"string","maxLength":60},"evidence":{"type":"string","maxLength":100},"expected":{"type":"string","maxLength":80},"box":{"type":"array","items":{"type":"integer","minimum":0,"maximum":1000},"minItems":4,"maxItems":4},"region":{"type":"string","enum":["TOP_LEFT","TOP_CENTER","TOP_RIGHT","MID_LEFT","MID_CENTER","MID_RIGHT","BOTTOM_LEFT","BOTTOM_CENTER","BOTTOM_RIGHT"]},"destination":{"type":"array","items":{"type":"integer","minimum":0,"maximum":1000},"minItems":4,"maxItems":4},"destinationEvidence":{"type":"string","maxLength":100}},"required":["goal","safe","gesture","item","evidence","expected"],"additionalProperties":false}""")
}
