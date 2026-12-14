# End-to-end check of the Fire Risk contracts through the gateway:
#   C16 (Fire Risk -> Biodiversity), C17 (Fire Risk -> Analytics) and C15 (latest assessment for Incident).
# Start the stack first (scripts/Start-Reverde.ps1). Usage: ./Test-FireRisk.ps1 [-PortOffset 0]
param([int]$PortOffset=0)
$ErrorActionPreference='Stop'
$gateway="http://localhost:$((18080+$PortOffset))"
$results=New-Object System.Collections.Generic.List[object]
function Add-Result($name,$ok,$details){$results.Add([pscustomobject]@{Check=$name;Status=$(if($ok){'PASS'}else{'FAIL'});Details=$details})}
function Get-StatusCode($script){
  try{& $script|Out-Null;return 200}catch{
    if($_.Exception.Response){return [int]$_.Exception.Response.StatusCode}else{return -1}}
}
function Send($method,$path,$body){
  $p=@{Method=$method;Uri="$gateway$path";TimeoutSec=15;ContentType='application/json'}
  if($null -ne $body){$p.Body=($body|ConvertTo-Json -Depth 5)}
  Invoke-RestMethod @p
}
$now=(Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
$zone=$null;$emptyZone=$null;$weather=$null;$calc=$null
try{
  # C16 setup: a real zone in Biodiversity
  $zone=Send POST '/forests/api/forest-zones' @{name="Smoke test $([guid]::NewGuid().ToString('N').Substring(0,6))";governorate='Jendouba';latitude=36.8;longitude=8.7}
  $emptyZone=Send POST '/forests/api/forest-zones' @{name="Smoke empty $([guid]::NewGuid().ToString('N').Substring(0,6))";governorate='Bizerte';latitude=37.2;longitude=9.8}
  Add-Result 'Biodiversity zone created' ($zone.id -gt 0) "zone $($zone.id)"

  # C16: Fire Risk validates the zone before saving
  $weather=Send POST '/fire-risk/weather-records' @{forestZoneId=$zone.id;temperatureCelsius=38.5;humidityPercent=22;windSpeedKph=35;rainfallMm=0;recordedAt=$now}
  Add-Result 'C16 weather record saved for a real zone' ($weather.id -gt 0) "record $($weather.id)"
  $code=Get-StatusCode { Send POST '/fire-risk/weather-records' @{forestZoneId=999999;temperatureCelsius=20;humidityPercent=50;windSpeedKph=10;rainfallMm=0;recordedAt=$now} }
  Add-Result 'C16 unknown zone rejected with 404' ($code -eq 404) "HTTP $code"

  # C17: Analytics directly, then through Fire Risk
  $prediction=Send POST '/analytics/predict/fire-risk' @{forestZoneId=$zone.id;latitude=36.8;longitude=8.7;temperatureCelsius=38.5;humidityPercent=22;windSpeedKph=35;rainfallMm=0;recordedAt=$now}
  Add-Result 'C17 Analytics prediction' ($prediction.riskScore -eq 81 -and $prediction.riskLevel -eq 'VERY_HIGH') "score $($prediction.riskScore), $($prediction.riskLevel), $($prediction.modelVersion)"
  $calc=Send POST '/fire-risk/risk-assessments/calculate' @{weatherRecordId=$weather.id}
  Add-Result 'C17 Fire Risk used Analytics' ($calc.source -eq 'ANALYTICS' -and $calc.assessment.riskScore -eq 81) "source $($calc.source), score $($calc.assessment.riskScore), level $($calc.assessment.riskLevel)"
  $code=Get-StatusCode { Send POST '/fire-risk/risk-assessments/calculate' @{weatherRecordId=999999} }
  Add-Result 'Calculate with unknown weather record gives 404' ($code -eq 404) "HTTP $code"

  # C15: what Incident reads
  $latest=Send GET "/fire-risk/risk-assessments/latest?forestZoneId=$($zone.id)" $null
  Add-Result 'C15 latest assessment for the zone' ($latest.id -eq $calc.assessment.id -and $latest.riskScore -eq 81) "assessment $($latest.id), $($latest.riskLevel)"
  $code=Get-StatusCode { Send GET "/fire-risk/risk-assessments/latest?forestZoneId=$($emptyZone.id)" $null }
  Add-Result 'C15 zone without assessment gives 404' ($code -eq 404) "HTTP $code"
  $code=Get-StatusCode { Send GET '/fire-risk/risk-assessments/latest?forestZoneId=abc' $null }
  Add-Result 'C15 invalid forestZoneId gives 400' ($code -eq 400) "HTTP $code"
}catch{
  Add-Result 'Unexpected error' $false $_.Exception.Message
}finally{
  # Clean up in dependency order; ignore failures
  if($calc){try{Send DELETE "/fire-risk/risk-assessments/$($calc.assessment.id)" $null|Out-Null}catch{}}
  if($weather){try{Send DELETE "/fire-risk/weather-records/$($weather.id)" $null|Out-Null}catch{}}
  if($zone){try{Send DELETE "/forests/api/forest-zones/$($zone.id)" $null|Out-Null}catch{}}
  if($emptyZone){try{Send DELETE "/forests/api/forest-zones/$($emptyZone.id)" $null|Out-Null}catch{}}
}
$results|Format-Table -AutoSize -Wrap
if(@($results|Where-Object Status -eq 'FAIL').Count){exit 1}
Write-Output 'Fire Risk contracts C15, C16 and C17 passed through the gateway.'
