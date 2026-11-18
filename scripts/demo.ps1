param(
    [Parameter(Mandatory = $true)]
    [ValidateSet('Before', 'After', 'Verify')]
    [string]$Phase,

    [Parameter(Mandatory = $true)]
    [Guid]$CarId,

    [string]$BaseUrl = 'http://localhost:8080'
)

$ErrorActionPreference = 'Stop'
$carUrl = "$($BaseUrl.TrimEnd('/'))/api/cars/$CarId"
$callId = 'eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee'
$firstId = '11111111-1111-4111-8111-111111111111'
$delayedId = '22222222-2222-4222-8222-222222222222'
$thirdId = '33333333-3333-4333-8333-333333333333'
$callUrl = "$carUrl/pit-calls/$callId"
$replayUrl = "$callUrl/replay"

function Send-Sample {
    param(
        [string]$SampleId,
        [long]$EventTimeMs,
        [int]$SpeedKph,
        [int]$BrakePercent
    )

    $body = @{
        eventTimeMs = $EventTimeMs
        speedKph = $SpeedKph
        brakePercent = $BrakePercent
    } | ConvertTo-Json -Compress

    Invoke-RestMethod -Method Put -Uri "$carUrl/telemetry/$SampleId" -ContentType 'application/json' -Body $body
}

function Assert-Equal {
    param($Actual, $Expected, [string]$Label)

    if ($Actual -ne $Expected) {
        throw "$Label expected '$Expected', got '$Actual'."
    }
}

switch ($Phase) {
    'Before' {
        $null = Send-Sample -SampleId $firstId -EventTimeMs 1000 -SpeedKph 288 -BrakePercent 0
        $null = Send-Sample -SampleId $thirdId -EventTimeMs 3000 -SpeedKph 164 -BrakePercent 35
        $null = Invoke-RestMethod -Method Put -Uri $callUrl -ContentType 'application/json' -Body '{"eventTimeMs":3500}'
    }
    'After' {
        $firstDelivery = Send-Sample -SampleId $delayedId -EventTimeMs 2000 -SpeedKph 232 -BrakePercent 95
        $retry = Send-Sample -SampleId $delayedId -EventTimeMs 2000 -SpeedKph 232 -BrakePercent 95
        Assert-Equal $retry.arrivalOrder $firstDelivery.arrivalOrder 'Identical retry arrival order'

        $conflictStatus = $null
        try {
            $null = Send-Sample -SampleId $delayedId -EventTimeMs 2000 -SpeedKph 232 -BrakePercent 96
        } catch {
            if ($null -eq $_.Exception.Response) {
                throw
            }
            $conflictStatus = [int]$_.Exception.Response.StatusCode
        }
        Assert-Equal $conflictStatus 409 'Changed retry HTTP status'
    }
}

$replay = Invoke-RestMethod -Method Get -Uri $replayUrl
Assert-Equal $replay.pitCall.eventTimeMs 3500 'Pit-call event time'
Assert-Equal $replay.pitCall.arrivalCutoff 2 'Saved arrival cutoff'
Assert-Equal ($replay.asKnown.samples.sampleId -join ',') "$firstId,$thirdId" 'Saved sample IDs'
Assert-Equal ($replay.asKnown.samples.eventTimeMs -join ',') '1000,3000' 'Saved event times'
Assert-Equal ($replay.asKnown.samples.arrivalOrder -join ',') '1,2' 'Saved arrival order'
Assert-Equal ($replay.asKnown.samples.speedKph -join ',') '288,164' 'Saved speeds'
Assert-Equal ($replay.asKnown.samples.brakePercent -join ',') '0,35' 'Saved braking values'
Assert-Equal $replay.asKnown.peakBrakePercent 35 'Saved peak braking'

if ($Phase -eq 'Before') {
    Assert-Equal ($replay.completed.samples.sampleId -join ',') "$firstId,$thirdId" 'Initial replay sample IDs'
    Assert-Equal $replay.completed.peakBrakePercent 35 'Initial replay peak braking'
} else {
    Assert-Equal ($replay.completed.samples.sampleId -join ',') "$firstId,$delayedId,$thirdId" 'Completed replay sample IDs'
    Assert-Equal ($replay.completed.samples.eventTimeMs -join ',') '1000,2000,3000' 'Completed replay event times'
    Assert-Equal ($replay.completed.samples.arrivalOrder -join ',') '1,3,2' 'Arrival order in the event-time replay'
    Assert-Equal $replay.completed.peakBrakePercent 95 'Completed replay peak braking'
}

Write-Host "$Phase checks passed for car $CarId."
$replay | ConvertTo-Json -Depth 10